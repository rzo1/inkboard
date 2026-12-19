package dev.inkboard.spi.net.http;

import dev.inkboard.spi.net.BlockedUrlException;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.spi.net.UrlRedaction;
import dev.inkboard.spi.net.http.OutboundHttpException.Kind;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The one outbound HTTP helper of Inkboard (calendar feeds and CalDAV, DWD, transit providers): SSRF guard on every
 * hop, manual redirects, one deadline over the whole fetch, on top of an {@link OutboundTransport}
 * ({@link JdkOutboundTransport} in production). JDK and Jakarta only.
 *
 * <ul>
 *   <li><b>One deadline</b> ({@link OutboundRequest#timeout}, or the earlier {@link OutboundRequest#deadline}) for the
 *       whole fetch: the guard's DNS lookups, every redirect hop, each with its headers and body. A chain of slow
 *       redirects cannot take n x the timeout.</li>
 *   <li><b>DNS inside the deadline.</b> The guard ({@link UrlGuard#check}: resolves the host, every address must be
 *       allowed, registers the host with the JVM-wide resolver guard) runs on a virtual thread; the caller waits for
 *       it at most until the deadline. A lookup that hangs ends the fetch with a timeout like a stalled exchange; the
 *       lookup itself cannot be interrupted and finishes on its own thread.</li>
 *   <li><b>Exactly the checked URL is fetched</b> (no normalization in between), so the client's own lookup at
 *       connect time hits the JVM address cache entry of the check and the resolver guard's connect-time policy
 *       applies to the registered host.</li>
 *   <li><b>Redirects</b> (301, 302, 303, 307, 308) are followed manually, up to {@link OutboundRequest#maxRedirects},
 *       each target checked by the guard again. Once a hop resolved to public addresses only, every later hop is
 *       checked with {@link UrlGuardPolicy#PUBLIC_ONLY} (plus the guard's loopback switch), so a public host cannot
 *       redirect the server into the LAN; a chain that starts in the LAN keeps the installation policy. {@code 303} turns the request into a {@code GET} without body
 *       (except {@code HEAD}); {@code 301/302} do so for {@code POST} only, as browsers do; every other method,
 *       including CalDAV {@code REPORT}, is repeated with its body. Secret headers
 *       ({@link OutboundRequest#secretHeader}, {@link OutboundRequest#basicAuth}) are only sent again on the same
 *       origin (scheme, host, port). {@link OutboundRequest#RETURN_REDIRECTS} returns the 3xx response instead.</li>
 *   <li>{@link #close()} (application undeploy) aborts running fetches, including pending guard lookups, and refuses
 *       new ones with {@link Kind#ABORTED}; it never waits.</li>
 * </ul>
 * Thread-safe; one long-lived instance per module, closed in {@code @PreDestroy}.
 */
public final class OutboundHttpClient implements AutoCloseable {

    private final UrlGuard guard;
    private final OutboundTransport transport;
    /** Runs the guard (DNS lookups) so that the caller can wait for it with the deadline. */
    private final ExecutorService guardExecutor =
            Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("inkboard-outbound-guard-", 0).factory());
    /** Guard checks callers are waiting for: completed by {@link #close()}, so no caller waits for a hung DNS. */
    private final java.util.Set<CompletableFuture<?>> pending = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    public OutboundHttpClient(UrlGuard guard, OutboundTransport transport) {
        this.guard = Objects.requireNonNull(guard, "guard");
        this.transport = Objects.requireNonNull(transport, "transport");
    }

    /** The guard in front of a {@link JdkOutboundTransport} with the default connect timeout. */
    public static OutboundHttpClient create(UrlGuard guard) {
        return new OutboundHttpClient(guard, new JdkOutboundTransport());
    }

    /** The guard in front of a {@link JdkOutboundTransport} with the given connect timeout. */
    public static OutboundHttpClient create(UrlGuard guard, Duration connectTimeout) {
        return new OutboundHttpClient(guard, new JdkOutboundTransport(connectTimeout));
    }

    /**
     * Executes the request. Any status is a normal response (a 3xx only with
     * {@link OutboundRequest#RETURN_REDIRECTS}); only blocked URLs, redirect problems and transport failures throw.
     */
    public OutboundResponse execute(OutboundRequest request) throws OutboundHttpException {
        Objects.requireNonNull(request, "request");
        long deadline = System.nanoTime() + request.timeout().toNanos();
        if (request.deadlineNanos() != null && request.deadlineNanos() - deadline < 0) {
            deadline = request.deadlineNanos();
        }
        OutboundRequest current = request;
        UrlGuardPolicy policy = guard.policy();
        UrlGuard.CheckedUrl checked = check(current, current.uri(), policy, deadline);
        for (int redirects = 0; ; redirects++) {
            if (checked.allPublic()) {
                // a public hop may not steer the chain into the LAN: from here on public addresses only (sticky)
                policy = UrlGuardPolicy.PUBLIC_ONLY.withLoopback(guard.policy().allowLoopback());
            }
            if (closed) {
                throw OutboundHttpException.aborted(current);
            }
            if (deadline - System.nanoTime() <= 0) {
                throw OutboundHttpException.timeout(current);
            }
            OutboundResponse response = transport.exchange(current, deadline);
            if (!response.isRedirect() || request.maxRedirects() == OutboundRequest.RETURN_REDIRECTS) {
                return response;
            }
            String location = response.header("location");
            if (location == null || location.isBlank()) {
                throw new OutboundHttpException(Kind.REDIRECT, "HTTP " + response.status() + " from "
                        + current.target() + " without a Location header", response.status(), null, null);
            }
            if (redirects >= request.maxRedirects()) {
                throw new OutboundHttpException(Kind.REDIRECT, "Too many redirects (more than "
                        + request.maxRedirects() + ") starting at " + request.target(), response.status(), null,
                        null);
            }
            URI next = resolve(current, location.strip());
            checked = check(current, next, policy, deadline);
            current = follow(current, response.status(), next);
        }
    }

    /** Runs the guard for {@code uri} on a virtual thread and waits for it at most until the deadline. */
    private UrlGuard.CheckedUrl check(OutboundRequest request, URI uri, UrlGuardPolicy policy, long deadline)
            throws OutboundHttpException {
        if (closed) {
            throw OutboundHttpException.aborted(request);
        }
        CompletableFuture<UrlGuard.CheckedUrl> check;
        try {
            // the caller's class loader: the guard registers hosts through it (OutboundHostRegistry)
            ClassLoader loader = Thread.currentThread().getContextClassLoader();
            check = CompletableFuture.supplyAsync(() -> {
                Thread.currentThread().setContextClassLoader(loader);
                try {
                    return guard.check(uri, policy);
                } catch (BlockedUrlException e) {
                    throw new java.util.concurrent.CompletionException(e);
                }
            }, guardExecutor);
        } catch (RejectedExecutionException e) {
            throw OutboundHttpException.aborted(request);
        }
        pending.add(check);
        if (closed) {
            check.cancel(true);
        }
        try {
            return check.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (java.util.concurrent.CancellationException e) {
            throw OutboundHttpException.aborted(request);
        } catch (TimeoutException e) {
            check.cancel(true);
            throw new OutboundHttpException(Kind.TIMEOUT, request.method() + " " + UrlRedaction.redact(uri)
                    + " did not complete within " + request.timeout().toMillis()
                    + " ms (timeout while resolving the host)");
        } catch (InterruptedException e) {
            check.cancel(true);
            Thread.currentThread().interrupt();
            throw closed ? OutboundHttpException.aborted(request) : OutboundHttpException.interrupted(request);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof BlockedUrlException blocked) {
                throw new OutboundHttpException(Kind.BLOCKED, blocked.getMessage(), -1, blocked.reason(), blocked);
            }
            if (closed) {
                throw OutboundHttpException.aborted(request);
            }
            throw new OutboundHttpException(Kind.NETWORK, "Checking " + UrlRedaction.redact(uri) + " failed ("
                    + (cause == null ? "unknown" : cause.getClass().getSimpleName()) + ")", cause);
        } finally {
            pending.remove(check);
        }
    }

    /** Resolves a {@code Location} against the URL that answered; tolerates unencoded spaces. */
    static URI resolve(OutboundRequest current, String location) throws OutboundHttpException {
        URI base = current.uri();
        try {
            return base.resolve(new URI(location));
        } catch (URISyntaxException e) {
            try {
                return base.resolve(new URI(location.replace(" ", "%20")));
            } catch (URISyntaxException again) {
                throw new OutboundHttpException(Kind.REDIRECT, "Invalid redirect target from " + current.target(),
                        again);
            }
        }
    }

    /** The request for the next hop: method rewriting, secrets only on the same origin. */
    static OutboundRequest follow(OutboundRequest previous, int status, URI next) {
        OutboundRequest request = previous;
        String method = previous.method().toUpperCase(Locale.ROOT);
        if ((status == 303 && !method.equals("HEAD")) || ((status == 301 || status == 302) && method.equals("POST"))) {
            request = request.withMethod("GET", null).withoutHeader("Content-Type");
        }
        if (!sameOrigin(previous.uri(), next)) {
            request = request.withoutSecrets();
        }
        return request.withUri(next);
    }

    static boolean sameOrigin(URI a, URI b) {
        return String.valueOf(a.getScheme()).equalsIgnoreCase(String.valueOf(b.getScheme()))
                && String.valueOf(a.getHost()).equalsIgnoreCase(String.valueOf(b.getHost()))
                && effectivePort(a) == effectivePort(b);
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    /** Aborts running fetches and pending guard lookups; later calls fail with {@link Kind#ABORTED}. Idempotent. */
    @Override
    public void close() {
        closed = true;
        guardExecutor.shutdownNow();
        for (CompletableFuture<?> check : pending) {
            check.cancel(true); // wakes the waiting caller even if the lookup itself ignores the interrupt
        }
        transport.close();
    }
}
