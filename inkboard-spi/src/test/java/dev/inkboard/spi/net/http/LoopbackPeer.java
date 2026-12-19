package dev.inkboard.spi.net.http;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A raw HTTP/1.1 peer on an ephemeral loopback port (no HTTP server library, no fixed port, no external network):
 * every accepted connection runs {@link Script} on a virtual thread. Records request heads and counts connections
 * and connections the client closed. {@link #close()} releases stalled scripts.
 */
final class LoopbackPeer implements AutoCloseable {

    /** What the peer does on one connection. */
    @FunctionalInterface
    interface Script {
        void run(Connection connection) throws Exception;
    }

    /** One accepted connection. */
    final class Connection {

        final Socket socket;
        final InputStream in;
        final OutputStream out;
        final int number;

        Connection(Socket socket, int number) throws IOException {
            this.socket = socket;
            this.in = socket.getInputStream();
            this.out = socket.getOutputStream();
            this.number = number;
        }

        /** Reads one request head (and a body of {@code Content-Length}); {@code null} at the end of the stream. */
        String readRequest() throws IOException {
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int matched = 0;
            byte[] end = {'\r', '\n', '\r', '\n'};
            int b;
            while (matched < 4) {
                b = in.read();
                if (b < 0) {
                    return null;
                }
                head.write(b);
                matched = b == end[matched] ? matched + 1 : (b == '\r' ? 1 : 0);
            }
            String text = head.toString(StandardCharsets.ISO_8859_1);
            for (String line : text.split("\r\n")) {
                if (line.toLowerCase().startsWith("content-length:")) {
                    int length = Integer.parseInt(line.substring(15).strip());
                    text += new String(in.readNBytes(length), StandardCharsets.UTF_8);
                }
            }
            heads.add(text);
            return text;
        }

        void write(String text) throws IOException {
            write(text.getBytes(StandardCharsets.ISO_8859_1));
        }

        void write(byte[] bytes) throws IOException {
            out.write(bytes);
            out.flush();
        }

        /** Blocks until the test ends. */
        void stall() throws InterruptedException {
            release.await(60, TimeUnit.SECONDS);
        }

        /** Waits for the client to close the connection: counts it if it does within {@code millis}. */
        void awaitClientClose(int millis) {
            try {
                socket.setSoTimeout(millis);
                while (in.read() >= 0) {
                    // discard
                }
                closedByClient.incrementAndGet();
            } catch (java.net.SocketTimeoutException e) {
                // still open
            } catch (IOException e) {
                closedByClient.incrementAndGet(); // reset
            }
        }

        boolean released() {
            return release.getCount() == 0;
        }
    }

    final List<String> heads = new CopyOnWriteArrayList<>();
    final AtomicInteger connections = new AtomicInteger();
    final AtomicInteger closedByClient = new AtomicInteger();
    private final CountDownLatch release = new CountDownLatch(1);
    private final ServerSocket server;
    private final Thread acceptor;

    LoopbackPeer(Script script) {
        try {
            server = new ServerSocket(0, 512, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        acceptor = Thread.ofVirtual().start(() -> {
            while (!server.isClosed()) {
                try {
                    Socket socket = server.accept();
                    int number = connections.incrementAndGet();
                    Thread.ofVirtual().start(() -> {
                        try (socket) {
                            script.run(new Connection(socket, number));
                        } catch (Exception e) {
                            // client went away or the test ended
                        }
                    });
                } catch (IOException e) {
                    return;
                }
            }
        });
    }

    URI uri(String pathAndQuery) {
        return URI.create("http://127.0.0.1:" + server.getLocalPort() + pathAndQuery);
    }

    int port() {
        return server.getLocalPort();
    }

    @Override
    public void close() throws Exception {
        release.countDown();
        server.close();
        acceptor.join(5_000);
    }
}
