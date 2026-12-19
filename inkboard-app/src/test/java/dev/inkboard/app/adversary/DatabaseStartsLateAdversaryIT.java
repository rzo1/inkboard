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
 * Adversary M6c round 1 (MAJOR): the database is not reachable yet when Inkboard starts.
 *
 * <p>On the NAS both containers start together (host reboot: the Docker daemon restarts containers by their
 * restart policy and does not honour compose's {@code depends_on}; also an external or slow PostgreSQL, crash
 * recovery after a power cut). Inkboard tries Flyway once at deployment; the connection is refused, the
 * deployment is aborted, and the TomEE process keeps running with nothing deployed: every URL answers 404,
 * {@code /health/ready} included, forever. {@code restart: unless-stopped} never restarts it (the process does not
 * exit), so the dashboard stays down until someone restarts the container by hand, although the database came
 * up seconds later.
 *
 * <p>Repro: the JDBC URL points at a loopback port on which nothing listens for the first seconds; then a TCP
 * proxy to the test PostgreSQL opens on that port. Expected: Inkboard becomes ready without a restart (retrying
 * the connection/migrations for a bounded time), or the JVM exits so the restart policy takes over.
 */
class DatabaseStartsLateAdversaryIT {

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Test
    void inkboardBecomesReadyWhenTheDatabaseComesUpAfterTheServer() throws Exception {
        TestDatabase database = TestPostgres.freshDatabase("late");
        URI real = URI.create(database.plainJdbcUrl().substring("jdbc:".length()));
        int port;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = probe.getLocalPort();
        }
        String lateUrl = "jdbc:postgresql://127.0.0.1:" + port + real.getPath();

        File war = new File(System.getProperty("inkboard.it.war"));
        Path work = Files.createDirectories(Path.of(System.getProperty("inkboard.it.workdir")));
        Path dataDir = Files.createTempDirectory(work, "data-late-");

        Map<String, String> properties = Map.of(
                "inkboard.data.dir", dataDir.toAbsolutePath().toString(),
                "inkboard.admin.bootstrap.password", "late-db-bootstrap-pw",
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
        Thread opener = new Thread(() -> {
            try {
                Thread.sleep(8_000);
                proxy.open();
            } catch (InterruptedException | IOException e) {
                Thread.currentThread().interrupt();
            }
        }, "late-db-opener");
        opener.setDaemon(true);
        opener.start();

        Configuration configuration = new Configuration().randomHttpPort();
        configuration.setDir(Files.createTempDirectory(work, "tomee-late-").toString());
        configuration.property("tomee.mp.scan", "all");
        Container container = new Container(configuration);
        try {
            try {
                container.deploy("", war, true);
            } catch (Exception | Error e) {
                // the deployment may fail; what counts is whether the server recovers
            }
            String base = "http://localhost:" + configuration.getHttpPort();
            opener.join(30_000);
            int status = -1;
            long deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos();
            while (System.nanoTime() < deadline) {
                try {
                    status = HTTP.send(HttpRequest.newBuilder(URI.create(base + "/health/ready"))
                            .timeout(Duration.ofSeconds(10)).GET().build(),
                            HttpResponse.BodyHandlers.discarding()).statusCode();
                } catch (IOException e) {
                    status = -1;
                }
                if (status == 200) {
                    break;
                }
                Thread.sleep(1_000);
            }
            assertThat(status)
                    .as("/health/ready 90 s after the database became reachable (the server process is still up)")
                    .isEqualTo(200);
        } finally {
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

    /** Minimal TCP forwarder from a loopback port to the test PostgreSQL. */
    private static final class Proxy implements AutoCloseable {
        private final int port;
        private final String targetHost;
        private final int targetPort;
        private final List<Socket> sockets = new CopyOnWriteArrayList<>();
        private volatile ServerSocket server;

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
                        out.write(buffer, 0, n);
                        out.flush();
                    }
                } catch (IOException ignored) {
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
