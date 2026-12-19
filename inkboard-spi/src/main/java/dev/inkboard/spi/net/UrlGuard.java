package dev.inkboard.spi.net;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * SSRF guard for user-supplied URLs (calendar subscriptions now, transit providers later).
 *
 * <p>A URL passes if it is an absolute {@code http}/{@code https} URL without embedded credentials
 * and <em>every</em> address its host resolves to is allowed by {@link #classify}. A host with one
 * public and one loopback address is blocked, otherwise an attacker could rely on the client
 * picking the second one.
 *
 * <p>Callers that follow redirects must call {@link #check} again for every redirect target
 * ({@code dev.inkboard.spi.net.http.OutboundHttpClient} does that for every outbound fetch). Once a hop of the
 * chain resolved to public addresses only, every later hop is checked with {@link UrlGuardPolicy#PUBLIC_ONLY} (plus
 * the loopback switch of this guard's policy) via {@link #check(URI, UrlGuardPolicy)}: a public host must never
 * redirect the server into the LAN (Private Network Access semantics); a LAN URL entered directly keeps working.
 *
 * <p><b>DNS rebinding.</b> {@code java.net.http.HttpClient} cannot be told to connect to a given
 * address without breaking TLS host name verification (SNI and certificate check use the host name),
 * so the client resolves the host again itself, possibly getting another answer (the JVM address cache
 * keeps answers 30 s; it may expire between check and connect, or be off). What each layer guarantees:
 * <ul>
 *   <li>This guard: at check time, every answer for the host is allowed by the policy.</li>
 *   <li>The JVM-wide resolver guard ({@code GuardedResolverProvider} in {@code inkboard-resolver.jar}):
 *       for <em>every</em> lookup of the JVM, no cloud metadata or link-local answer, in any notation
 *       ({@link AddressClassifier}).</li>
 *   <li>For hosts that passed this check: a passed check registers the host
 *       ({@link OutboundHostRegistry}, lower-cased, trailing dot removed, LRU of 1024 names), and the
 *       resolver guard applies this policy to every later answer for it, so a connect-time answer of
 *       loopback, unspecified or a unique-local address (unless the policy allows it) is refused too.
 *       Infrastructure names (database host, {@code localhost}, own host name) are exempt and never
 *       registered, so they keep resolving to whatever they resolve to.</li>
 * </ul>
 * Without the resolver jar (unit tests, a plain JVM) only the check-time guarantee holds. The guard
 * resolves {@code uri.getHost()} unchanged and callers hand exactly the checked URI to the client, so
 * the connect normally reuses the checked answer from the cache anyway.
 *
 * <p>Shared by every module that fetches user-supplied URLs (calendar, transit, ...): the core
 * produces one application-wide instance with the installation's policy; modules inject it. The class
 * only depends on the JDK.
 */
public final class UrlGuard {

    private final UrlGuardPolicy policy;
    private final HostResolver resolver;

    public UrlGuard(UrlGuardPolicy policy, HostResolver resolver) {
        this.policy = Objects.requireNonNull(policy, "policy");
        this.resolver = Objects.requireNonNull(resolver, "resolver");
    }

    /** Default policy with the JVM resolver. */
    public static UrlGuard withDefaults() {
        return new UrlGuard(UrlGuardPolicy.DEFAULT, HostResolver.system());
    }

    public UrlGuardPolicy policy() {
        return policy;
    }

    /** The same resolver with another policy (e.g. {@link UrlGuardPolicy#PUBLIC_ONLY} for fixed public sources). */
    public UrlGuard withPolicy(UrlGuardPolicy other) {
        return new UrlGuard(other, resolver);
    }

    /** A URL that passed the guard, with the addresses that were checked. */
    public record CheckedUrl(URI uri, List<InetAddress> addresses) {

        public CheckedUrl {
            Objects.requireNonNull(uri, "uri");
            addresses = List.copyOf(addresses);
        }

        /**
         * Whether every checked address is a public unicast address. A redirect chain that has passed a public hop
         * stays public ({@code OutboundHttpClient}): a public host must not steer the server into the LAN.
         */
        public boolean allPublic() {
            return !addresses.isEmpty() && addresses.stream().allMatch(a -> classify(a).isEmpty());
        }

        /** URL redacted: private feed URLs carry their secret in path or query. */
        @Override
        public String toString() {
            return "CheckedUrl[uri=" + UrlRedaction.redact(uri) + ", addresses=" + addresses + "]";
        }
    }

    /**
     * Checks scheme, host and all resolved addresses.
     *
     * @throws BlockedUrlException if the URL must not be fetched
     */
    public CheckedUrl check(URI uri) throws BlockedUrlException {
        return check(uri, policy);
    }

    /**
     * Checks scheme, host and all resolved addresses against {@code policy} instead of this guard's own policy (a
     * redirect hop after a public hop is checked with {@link UrlGuardPolicy#PUBLIC_ONLY}); the host is registered
     * with that policy for the connect-time resolver guard.
     *
     * @throws BlockedUrlException if the URL must not be fetched
     */
    public CheckedUrl check(URI uri, UrlGuardPolicy policy) throws BlockedUrlException {
        Objects.requireNonNull(policy, "policy");
        if (uri == null || !uri.isAbsolute() || uri.isOpaque()) {
            throw new BlockedUrlException(BlockReason.SCHEME, "Only absolute http and https URLs are allowed");
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new BlockedUrlException(BlockReason.SCHEME,
                    "Only http and https URLs are allowed, not '" + scheme + "'");
        }
        if (uri.getRawUserInfo() != null) {
            throw new BlockedUrlException(BlockReason.CREDENTIALS_IN_URL,
                    "The URL must not contain a user name or password; use the credential fields instead");
        }
        String host = hostOf(uri);
        if (host.isEmpty()) {
            throw new BlockedUrlException(BlockReason.NO_HOST, "The URL has no valid host name");
        }
        List<InetAddress> addresses;
        try {
            addresses = resolver.resolve(host);
        } catch (UnknownHostException e) {
            throw new BlockedUrlException(BlockReason.UNKNOWN_HOST, "Host '" + host + "' could not be resolved", e);
        }
        if (addresses == null || addresses.isEmpty()) {
            throw new BlockedUrlException(BlockReason.UNKNOWN_HOST, "Host '" + host + "' could not be resolved");
        }
        for (InetAddress address : addresses) {
            Optional<BlockReason> reason = policy.refusal(address);
            if (reason.isPresent()) {
                throw new BlockedUrlException(reason.get(), "Host '" + host + "' resolves to "
                        + address.getHostAddress() + ", which is not allowed (" + describe(reason.get()) + ")");
            }
        }
        // from now on the JVM-wide resolver guard applies this policy to every answer for the host, including the
        // HTTP client's own lookup at connect time (DNS rebinding)
        OutboundHostRegistry.register(host, policy);
        return new CheckedUrl(uri, addresses);
    }

    /**
     * The host exactly as {@code HttpClient} will resolve it ({@code uri.getHost()}): same case, a
     * trailing dot kept. Only the brackets of an IPv6 literal are removed (literals are never looked
     * up in DNS). Normalizing here would make the guard and the client resolve <em>different</em>
     * strings, and the JVM address cache is keyed by the exact string, so the client would do its
     * own, unchecked lookup. Empty if the URI has no host.
     */
    static String hostOf(URI uri) {
        String host = uri.getHost();
        if (host == null) {
            return "";
        }
        if (host.startsWith("[") && host.endsWith("]")) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    /**
     * Classifies an address independently of any policy ({@link AddressClassifier}, shared with the JVM-wide
     * resolver guard).
     *
     * @return empty for a public unicast address
     */
    public static Optional<BlockReason> classify(InetAddress address) {
        return AddressClassifier.classify(address);
    }

    private static String describe(BlockReason reason) {
        return switch (reason) {
            case UNSPECIFIED -> "unspecified address";
            case LOOPBACK -> "loopback address";
            case CLOUD_METADATA -> "cloud metadata address";
            case LINK_LOCAL -> "link-local address";
            case MULTICAST -> "multicast address";
            case RESERVED -> "reserved address";
            case UNIQUE_LOCAL -> "unique-local IPv6 address";
            case PRIVATE_NETWORK -> "private network address";
            default -> reason.name();
        };
    }
}
