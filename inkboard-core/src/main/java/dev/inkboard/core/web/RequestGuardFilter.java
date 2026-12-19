package dev.inkboard.core.web;

import dev.inkboard.core.auth.AuthService;
import dev.inkboard.core.auth.SessionCookie;
import dev.inkboard.spi.web.JsonRequests;
import dev.inkboard.spi.web.UploadEndpoint;
import jakarta.enterprise.inject.spi.CDI;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Checks every request before JAX-RS (CXF) sees it; a servlet filter, because CXF answers some
 * requests (and fails on others) before any JAX-RS filter runs.
 *
 * <ul>
 *   <li><b>{@code _wadl}</b>: CXF answers {@code ?_wadl} on any resource with a generated
 *       description of the API, before any JAX-RS filter and without a session. WADL is switched
 *       off in CXF itself ({@code WEB-INF/openejb-jar.xml}); as defence in depth any query
 *       parameter whose <em>decoded</em> name is {@code _wadl} (any case, so also {@code %5Fwadl},
 *       {@code _w%61dl}) is answered with 404 here.</li>
 *   <li><b>Malformed percent escapes</b> in the query string ({@code %ZZ}) and an <b>unknown
 *       charset</b> in {@code Content-Type} are client errors (400 JSON), not a 500 with a stack
 *       trace. Logged at DEBUG only, never with the query (it contains the Kindle token). A
 *       malformed escape in the <em>path</em> never gets here: Tomcat refuses it with 400 itself
 *       (JSON through the host's {@code JsonErrorReportValve} in {@code conf/server.xml}).</li>
 *   <li><b>Request bodies</b> are read here, before authentication, into a bounded buffer:
 *       <ul>
 *         <li>limit {@link #UNAUTHENTICATED_MAX_BYTES} without a valid session (login is the only
 *             body ever needed then), {@link JsonRequests#MAX_BYTES} with one; the Kindle image
 *             request may have no body. A larger {@code Content-Length} is refused with 413 before
 *             anything is read, a body without length as soon as it exceeds the limit;</li>
 *         <li>one real deadline of {@link #BODY_DEADLINE} for the whole body (408): before every
 *             blocking read the remaining time becomes the connection's read timeout
 *             ({@link SocketReadTimeout}; if that is unavailable, the connector's
 *             {@code connectionTimeout} bounds each read instead). A read that times out ends in
 *             Tomcat's own 408, rendered as JSON by the error pages in {@code WEB-INF/web.xml};</li>
 *         <li>the first {@link #UNAUTHENTICATED_MAX_BYTES} of every body are read without any
 *             shared resource; only a body that goes beyond them (only possible with a session)
 *             needs one of {@link #CONCURRENT_BODIES} buffering permits (at most 8 MiB of large
 *             buffers), taken once those bytes have arrived; none free within 2 s: 503 with
 *             {@code Retry-After};</li>
 *         <li>every refusal sets {@code Connection: close} and cuts the read timeout to 1 ms; with
 *             {@code maxSwallowSize="0"} on the connector Tomcat then closes the connection instead
 *             of draining the unread rest of the body on the worker thread. So a slow sender holds
 *             a worker thread for at most about the deadline.</li>
 *       </ul></li>
 *   <li><b>Uploads</b> ({@link UploadEndpoint} beans of the modules, e.g. photos): a {@code POST} with a valid
 *       session to exactly such a path may be as large as the endpoint allows (at most {@link #UPLOAD_MAX_BYTES}),
 *       with the endpoint's deadline instead of {@link #BODY_DEADLINE}; beyond the first
 *       {@link #UNAUTHENTICATED_MAX_BYTES} it needs one of {@link #CONCURRENT_UPLOADS} upload permits (a pool of its
 *       own, so uploads never take the permits of normal requests).</li>
 * </ul>
 */
@WebFilter(filterName = "inkboard-request-guard", urlPatterns = "/*")
public class RequestGuardFilter implements Filter {

    private static final Logger LOG = LogManager.getLogger(RequestGuardFilter.class);

    /** Body limit for a request without a valid session (login: password JSON). */
    public static final int UNAUTHENTICATED_MAX_BYTES = 8 * 1024;
    /** Overall deadline for reading one request body. */
    public static final Duration BODY_DEADLINE = Duration.ofSeconds(10);
    /** How many bodies may be buffered at the same time. */
    public static final int CONCURRENT_BODIES = 8;
    /** Hard cap of an upload body, whatever an endpoint asks for. */
    public static final long UPLOAD_MAX_BYTES = 100L * 1024 * 1024;
    /** How many upload bodies may be buffered at the same time. */
    public static final int CONCURRENT_UPLOADS = 2;
    /** How long a request waits for a buffering permit before it gets 503. */
    private static final Duration PERMIT_WAIT = Duration.ofSeconds(2);

    /** A {@code %} not followed by two hex digits. */
    private static final Pattern BAD_ESCAPE = Pattern.compile("%(?![0-9A-Fa-f]{2})");
    private static final Pattern KINDLE_IMAGE = Pattern.compile("/api/targets/[^/]+/image\\.png");

    private final Semaphore buffers = new Semaphore(CONCURRENT_BODIES);
    private final Semaphore uploads = new Semaphore(CONCURRENT_UPLOADS);
    private volatile AuthService auth;

    /** The limits of one request body: size, deadline and the permit pool beyond the small part. */
    private record BodyLimit(int bytes, Duration deadline, Semaphore permits) {
    }

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) servletRequest;
        HttpServletResponse response = (HttpServletResponse) servletResponse;
        String query = request.getQueryString();
        if ((query != null && BAD_ESCAPE.matcher(query).find())
                || BAD_ESCAPE.matcher(request.getRequestURI()).find()) {
            LOG.debug("Malformed percent escape in a request to {}", request.getRequestURI());
            error(response, 400, "invalid_request", "Malformed URL encoding");
            return;
        }
        if (query != null && hasWadlParameter(query)) {
            error(response, 404, "not_found", "HTTP 404");
            return;
        }
        if (!knownCharset(request.getContentType())) {
            LOG.debug("Unknown charset in a request to {}", request.getRequestURI());
            error(response, 400, "invalid_request", "Unsupported charset");
            return;
        }
        long length = request.getContentLengthLong();
        if (length == 0 || !hasBody(request)) {
            chain.doFilter(request, response);
            return;
        }
        BodyLimit bodyLimit = bodyLimit(request);
        int limit = bodyLimit.bytes();
        SocketReadTimeout timeout = SocketReadTimeout.of(request);
        if (length > limit) {
            abandon(timeout);
            tooLarge(response, limit);
            return;
        }
        long deadline = System.nanoTime() + bodyLimit.deadline().toNanos();
        byte[] body;
        try {
            body = readBody(request.getInputStream(), limit, deadline, timeout, bodyLimit.permits());
        } catch (BodyTimeoutException e) {
            abandon(timeout);
            response.setHeader("Connection", "close");
            error(response, 408, "timeout", "The request body was not received in time");
            return;
        } catch (BusyException e) {
            abandon(timeout);
            response.setHeader("Retry-After", "1");
            response.setHeader("Connection", "close");
            error(response, 503, "busy", "Too many uploads at the same time");
            return;
        } catch (IOException e) {
            // the connection broke or stalled (read timeout): a client error, not a 500
            LOG.debug("Request body of {} could not be read: {}", request.getRequestURI(), e.toString());
            abandon(timeout);
            response.setHeader("Connection", "close");
            boolean late = System.nanoTime() - deadline >= 0;
            error(response, late ? 408 : 400, late ? "timeout" : "invalid_request",
                    late ? "The request body was not received in time" : "The request body could not be read");
            return;
        }
        if (body == null) {
            abandon(timeout);
            tooLarge(response, limit);
            return;
        }
        timeout.restore();
        chain.doFilter(new BufferedBodyRequest(request, body), response);
    }

    /**
     * Reads the body: the first {@link #UNAUTHENTICATED_MAX_BYTES} without any shared resource (so
     * slow anonymous senders cannot block anybody else); a longer body (only possible with a
     * session) needs one of {@link #CONCURRENT_BODIES} permits, taken once that much has arrived.
     *
     * @return the body, or {@code null} if it is longer than {@code limit}
     */
    private byte[] readBody(InputStream in, int limit, long deadline, SocketReadTimeout timeout, Semaphore permits)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(limit, 8192));
        if (!readInto(in, out, Math.min(limit, UNAUTHENTICATED_MAX_BYTES), limit, deadline, timeout)) {
            return out.size() > limit ? null : out.toByteArray();
        }
        // more than the small part is coming
        if (limit <= UNAUTHENTICATED_MAX_BYTES) {
            return null;
        }
        boolean permit;
        try {
            permit = permits.tryAcquire(PERMIT_WAIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            permit = false;
        }
        if (!permit) {
            throw new BusyException();
        }
        try {
            readInto(in, out, limit, limit, deadline, timeout);
            return out.size() > limit ? null : out.toByteArray();
        } finally {
            permits.release();
        }
    }

    /**
     * Reads until end of stream or until more than {@code until} bytes are in {@code out}; every
     * blocking read waits at most until the deadline.
     *
     * @return true if the body continues beyond {@code until}, false at end of stream
     * @throws BodyTimeoutException when the deadline passes
     */
    private static boolean readInto(InputStream in, ByteArrayOutputStream out, int until, int limit,
            long deadline, SocketReadTimeout timeout) throws IOException {
        byte[] buffer = new byte[8192];
        while (true) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                throw new BodyTimeoutException();
            }
            timeout.set(Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining)));
            int read;
            try {
                read = in.read(buffer, 0, Math.min(buffer.length, until + 1 - out.size()));
            } catch (IOException e) {
                if (System.nanoTime() - deadline >= 0) {
                    throw new BodyTimeoutException();
                }
                throw e;
            }
            if (read == -1) {
                return false;
            }
            out.write(buffer, 0, read);
            if (out.size() > limit) {
                return false;
            }
            if (out.size() > until) {
                return true;
            }
        }
    }

    static final class BusyException extends IOException {
        BusyException() {
            super("no buffering permit");
        }
    }

    /**
     * The rest of a refused body is never read: with {@code maxSwallowSize="0"} Tomcat still makes
     * one blocking read when it ends the request (and only then closes the connection), so the read
     * timeout is cut to 1 ms; the connection is closed right after the answer instead of holding the
     * worker thread for another {@code connectionTimeout}.
     */
    private static void abandon(SocketReadTimeout timeout) {
        timeout.set(1);
    }

    /** True if a query parameter's decoded name is {@code _wadl} (any case). */
    static boolean hasWadlParameter(String query) {
        for (String parameter : query.split("[&;]")) {
            int equals = parameter.indexOf('=');
            String name = equals < 0 ? parameter : parameter.substring(0, equals);
            try {
                name = URLDecoder.decode(name, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                return true; // not decodable: refuse rather than guess what CXF makes of it
            }
            if ("_wadl".equalsIgnoreCase(name.strip())) {
                return true;
            }
        }
        return false;
    }

    /** False if {@code Content-Type} names a charset the JVM does not know. */
    static boolean knownCharset(String contentType) {
        if (contentType == null) {
            return true;
        }
        for (String parameter : contentType.split(";")) {
            int equals = parameter.indexOf('=');
            if (equals < 0 || !"charset".equalsIgnoreCase(parameter.substring(0, equals).strip())) {
                continue;
            }
            String charset = parameter.substring(equals + 1).strip();
            if (charset.length() >= 2 && charset.startsWith("\"") && charset.endsWith("\"")) {
                charset = charset.substring(1, charset.length() - 1);
            }
            try {
                if (charset.isEmpty() || !Charset.isSupported(charset)) {
                    return false;
                }
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        return true;
    }

    /** POST/PUT/PATCH/DELETE, or anything that announces a body. */
    private static boolean hasBody(HttpServletRequest request) {
        return request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null;
    }

    private BodyLimit bodyLimit(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (KINDLE_IMAGE.matcher(path).matches()) {
            return new BodyLimit(0, BODY_DEADLINE, buffers);
        }
        if (!hasSession(request)) {
            return new BodyLimit(UNAUTHENTICATED_MAX_BYTES, BODY_DEADLINE, buffers);
        }
        if ("POST".equals(request.getMethod())) {
            UploadEndpoint upload = uploadEndpoint(path);
            if (upload != null) {
                long max = Math.max(JsonRequests.MAX_BYTES, Math.min(UPLOAD_MAX_BYTES, upload.maxBytes()));
                Duration deadline = upload.deadline() == null || upload.deadline().isNegative()
                        ? BODY_DEADLINE : upload.deadline();
                return new BodyLimit((int) max, deadline, uploads);
            }
        }
        return new BodyLimit(JsonRequests.MAX_BYTES, BODY_DEADLINE, buffers);
    }

    /** The module endpoint that takes uploads at exactly this path, or {@code null}. */
    private static UploadEndpoint uploadEndpoint(String path) {
        try {
            for (UploadEndpoint endpoint : CDI.current().select(UploadEndpoint.class)) {
                if (path.equals(endpoint.path())) {
                    return endpoint;
                }
            }
        } catch (RuntimeException e) {
            LOG.debug("Upload endpoints unavailable in the request guard", e);
        }
        return null;
    }

    private boolean hasSession(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return false;
        }
        for (Cookie cookie : cookies) {
            if (SessionCookie.NAME.equals(cookie.getName())) {
                try {
                    // RFC 2965 clients (e.g. the JDK's CookieManager) quote the value; JAX-RS strips the quotes
                    String value = cookie.getValue();
                    if (value != null && value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                        value = value.substring(1, value.length() - 1);
                    }
                    if (auth().session(value).isPresent()) {
                        return true;
                    }
                } catch (RuntimeException e) {
                    LOG.debug("Session lookup failed in the request guard", e);
                    return false;
                }
            }
        }
        return false;
    }

    /** Looked up lazily: the filter is created by Tomcat, CDI may not be ready at that time. */
    private AuthService auth() {
        AuthService service = auth;
        if (service == null) {
            service = CDI.current().select(AuthService.class).get();
            auth = service;
        }
        return service;
    }

    /**
     * At most {@code limit} bytes before {@code deadlineNanos} ({@link System#nanoTime()});
     * {@code null} as soon as the body is longer.
     *
     * @throws BodyTimeoutException when the deadline passes before the body is complete
     */
    static byte[] readBounded(InputStream in, int limit, long deadlineNanos) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(limit, 8192));
        readInto(in, out, limit, limit, deadlineNanos, SocketReadTimeout.NONE);
        return out.size() > limit ? null : out.toByteArray();
    }

    static final class BodyTimeoutException extends IOException {
        BodyTimeoutException() {
            super("request body deadline exceeded");
        }
    }

    private static void tooLarge(HttpServletResponse response, int limit) throws IOException {
        // the rest of the body is not read: close the connection instead of draining it
        response.setHeader("Connection", "close");
        error(response, 413, "too_large", "The request body is larger than " + limit + " bytes");
    }

    private static void error(HttpServletResponse response, int status, String code, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType(Responses.JSON);
        response.setHeader("Cache-Control", Responses.NO_STORE);
        byte[] body = Responses.errorBody(code, message, java.util.List.of(), null).toString()
                .getBytes(StandardCharsets.UTF_8);
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
        response.flushBuffer();
    }

    /** The request with its (bounded, already read) body served from memory. */
    private static final class BufferedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        BufferedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return in.read(b, off, len);
                }

                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new IllegalStateException("not supported");
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            String encoding = getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(getInputStream(),
                    encoding == null ? StandardCharsets.UTF_8 : java.nio.charset.Charset.forName(encoding)));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }
}
