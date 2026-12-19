package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M1 round 4: end-to-end findings against the packaged WAR (tomee-embedded).
 *
 * <p>MAJOR findings always run; MINOR ones only with {@code -Dinkboard.adversary.minor=true}.
 */
class M1Adversary4IT {

    private static EmbeddedInkboard server;

    @BeforeAll
    static void start() throws Exception {
        server = EmbeddedInkboard.start();
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.close();
        }
    }

    /**
     * MAJOR. After {@code RequestGuardFilter} has answered a request without reading its whole body
     * (413 for a too large {@code Content-Length}, 408 at the body deadline) and set
     * {@code Connection: close}, Tomcat does NOT close the connection: {@code Http11Processor.endRequest}
     * drains ("swallows") the rest of the announced body (up to {@code maxSwallowSize}, default 2 MiB)
     * on the same worker thread, every read with the restored {@code connectionTimeout} of 10 s. A
     * client that trickles one byte every few seconds keeps that worker thread forever (jstack on the
     * real distribution: 200 of 200 {@code http-nio-*-exec} threads in
     * {@code IdentityInputFilter.end} for the whole attack). 200 anonymous sockets
     * ({@code POST /api/admin/targets}, {@code Content-Length: 8000} or {@code 100000}, one byte every
     * 5 s) exhaust {@code maxThreads}; the admin's login, the Kindle endpoint and
     * {@code /health/ready} are not served (probe: login timed out after 30 s; attack ran 70 s
     * without the server closing any of the 210 sockets). No reconnects needed, so this is the
     * round-3 lockout with 200 instead of 8 sockets, and it contradicts the filter's documented
     * bound ("a slow sender holds a thread for at most deadline plus that timeout").
     *
     * <p>Expected: a request the guard refused (413/408/400 with {@code Connection: close}) has its
     * connection closed right after the answer, without draining the body (e.g.
     * {@code maxSwallowSize="0"} on the connector, or an error state that disables swallowing).
     */
    @Test
    void aRefusedBodyIsNotDrainedOnAWorkerThread() throws Exception {
        URI base = URI.create(server.baseUrl());
        try (Socket socket = new Socket(base.getHost(), base.getPort())) {
            OutputStream out = socket.getOutputStream();
            out.write(("POST /api/admin/targets HTTP/1.1\r\nHost: " + base.getHost() + ":" + base.getPort()
                    + "\r\nContent-Type: application/json\r\nX-CSRF-Token: x\r\nContent-Length: 100000\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
            socket.setSoTimeout(5000);
            InputStream in = socket.getInputStream();
            String answer = readResponse(in);
            assertThat(answer).startsWith("HTTP/1.1 413");

            // the client keeps trickling the announced body; the server should already have closed
            socket.setSoTimeout(1000);
            boolean closed = false;
            long start = System.nanoTime();
            while (!closed && System.nanoTime() - start < 8_000_000_000L) {
                try {
                    out.write('x');
                    out.flush();
                    closed = in.read() == -1;
                } catch (SocketTimeoutException e) {
                    // still open, try again
                } catch (IOException e) {
                    closed = true; // reset by the server
                }
            }
            assertThat(closed).as("server closed the connection of a refused (413) body within 8 s "
                    + "while the client trickles it").isTrue();
        }
    }

    /** Reads one response with a Content-Length body. */
    private static String readResponse(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int contentLength = -1;
        int headerEnd = -1;
        while (true) {
            int b = in.read();
            if (b == -1) {
                break;
            }
            buffer.write(b);
            String text = buffer.toString(StandardCharsets.ISO_8859_1);
            if (headerEnd < 0 && text.endsWith("\r\n\r\n")) {
                headerEnd = text.length();
                for (String line : text.split("\r\n")) {
                    if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
                        contentLength = Integer.parseInt(line.substring(15).strip());
                    }
                }
                if (contentLength <= 0) {
                    break;
                }
            }
            if (headerEnd >= 0 && text.length() - headerEnd >= contentLength) {
                break;
            }
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }
}
