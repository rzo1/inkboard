package dev.inkboard.app.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.testsupport.TestDatabase;
import dev.inkboard.testsupport.TestPostgres;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.tomee.embedded.Configuration;
import org.apache.tomee.embedded.Container;
import org.junit.jupiter.api.Test;

/**
 * Adversary M6c round 1 (MAJOR): a database that stops answering (TCP open, no reply: PostgreSQL frozen, an I/O
 * stall of the pool, a network partition) hangs {@code /health/ready} and the Kindle endpoint indefinitely.
 *
 * <p>The pools validate with {@code ValidationQuery = SELECT 1} / {@code TestOnBorrow}, but neither the driver
 * ({@code socketTimeout}, {@code connectTimeout}) nor the pool ({@code ValidationQueryTimeout}) has a client-side
 * deadline, and {@code statement_timeout} is enforced by the (frozen) server. resources.xml claimed
 * "MaxWaitTime keeps /health/ready fast when the pool is exhausted or the database is gone". Live repro against
 * {@code run-local.sh}: {@code docker pause} of the PostgreSQL container: {@code /health/ready} and
 * {@code GET /api/targets/{id}/image.png} both still had no answer after 40 s / 60 s (curl timeout); every such
 * request parks a Tomcat thread until the TCP connection dies (hours with default keepalive).
 *
 * <p>Repro here: the server's JDBC URL goes through a loopback proxy; after startup the proxy stops forwarding
 * (connections stay open). Expected: {@code /health/ready} answers (503) within the healthcheck budget (10 s).
 */
class FrozenDatabaseReadinessAdversaryIT {

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Test
    void inkboardBecomesReadyWhenTheDatabaseComesUpAfterTheServer() throws Exception {
        TestDatabase database = TestPostgres.freshDatabase("frozen");
        URI real = URI.create(database.plainJdbcUrl().substring("jdbc:".length()));
        int port;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = probe.getLocalPort();
        }
        String lateUrl = "jdbc:postgresql://127.0.0.1:" + port + real.getPath();

        File war = new File(System.getProperty("inkboard.it.war"));
        Path work = Files.createDirectories(Path.of(System.getProperty("inkboard.it.workdir")));
        Path dataDir = Files.createTempDirectory(work, "data-frozen-");

        Map<String, String> properties = Map.of(
                "inkboard.data.dir", dataDir.toAbsolutePath().toString(),
                "inkboard.admin.bootstrap.password", "frozen-db-bootstrap-pw",
                "inkboard.db.url", lateUrl,
                "inkboard.db.user", database.user(),
                "inkboard.db.password", database.password());
        Map<String, String> previous = new java.util.HashMap<>();
        properties.forEach((k, v) -> {
            String old = System.setProperty(k, v);
            if (old != null) {
                previous.put(k, old);
            }
        });

        Proxy proxy = new Proxy(port, real.getHost(), real.getPort());
        proxy.open();

        Configuration configuration = new Configuration().randomHttpPort();
        configuration.setDir(Files.createTempDirectory(work, "tomee-frozen-").toString());
        configuration.property("tomee.mp.scan", "all");
        Container container = new Container(configuration);
        try {
            container.deploy("", war, true);
            String base = "http://localhost:" + configuration.getHttpPort();
            assertThat(ready(base)).isEqualTo(200);
            proxy.frozen = true;
            int status;
            try {
                status = ready(base);
            } catch (java.net.http.HttpTimeoutException e) {
                status = -1;
            }
            assertThat(status).as("/health/ready with a database that does not answer (-1: no answer in 15 s)")
                    .isEqualTo(503);
        } finally {
            proxy.frozen = false;
            try {
                container.close();
            } finally {
                proxy.close();
                properties.keySet().forEach(k -> {
                    if (previous.containsKey(k)) {
                        System.setProperty(k, previous.get(k));
                    } else {
                        System.clearProperty(k);
                    }
                });
            }
        }
    }

    private static int ready(String base) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(base + "/health/ready")).timeout(Duration.ofSeconds(15))
                .GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    /** Minimal TCP forwarder from a loopback port to the test PostgreSQL. */
    private static final class Proxy implements AutoCloseable {
        private final int port;
        private final String targetHost;
        private final int targetPort;
        private final List<Socket> sockets = new CopyOnWriteArrayList<>();
        private volatile ServerSocket server;
        volatile boolean frozen;

        Proxy(int port, String targetHost, int targetPort) {
            this.port = port;
            this.targetHost = targetHost;
            this.targetPort = targetPort;
        }

        void open() throws IOException {
            ServerSocket socket = new ServerSocket();
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
            server = socket;
            Thread acceptor = new Thread(() -> {
                while (!socket.isClosed()) {
                    try {
                        Socket client = socket.accept();
                        Socket upstream = new Socket(targetHost, targetPort);
                        sockets.add(client);
                        sockets.add(upstream);
                        pump(client.getInputStream(), upstream.getOutputStream());
                        pump(upstream.getInputStream(), client.getOutputStream());
                    } catch (IOException e) {
                        return;
                    }
                }
            }, "late-db-proxy");
            acceptor.setDaemon(true);
            acceptor.start();
        }

        private void pump(InputStream in, OutputStream out) {
            Thread t = new Thread(() -> {
                byte[] buffer = new byte[16 * 1024];
                try {
                    for (int n; (n = in.read(buffer)) >= 0; ) {
                        while (frozen) {
                            Thread.sleep(100);
                        }
                        out.write(buffer, 0, n);
                        out.flush();
                    }
                } catch (IOException | InterruptedException ignored) {
                    // connection closed
                } finally {
                    try {
                        out.close();
                    } catch (IOException ignored) {
                        // closed
                    }
                }
            }, "late-db-pump");
            t.setDaemon(true);
            t.start();
        }

        @Override
        public void close() throws IOException {
            if (server != null) {
                server.close();
            }
            List<Socket> all = new ArrayList<>(sockets);
            for (Socket s : all) {
                s.close();
            }
        }
    }
}
