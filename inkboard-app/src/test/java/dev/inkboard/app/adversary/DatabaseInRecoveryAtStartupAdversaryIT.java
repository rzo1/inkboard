package dev.inkboard.app.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.testsupport.TestDatabase;
import dev.inkboard.testsupport.TestPostgres;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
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
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.tomee.embedded.Configuration;
import org.apache.tomee.embedded.Container;
import org.junit.jupiter.api.Test;

/**
 * Adversary M6c round 2 (MAJOR): PostgreSQL that is up but still starting (crash recovery after a power cut, or
 * the first seconds after a container restart) stops Inkboard for good.
 *
 * <p>While PostgreSQL starts or replays its WAL it accepts TCP connections and answers every login with
 * {@code FATAL 57P03 "the database system is starting up"} (class 57, not 08). {@code InkboardStartup.unreachable}
 * only treats class 08, {@code PoolExhaustedException}, {@code ConnectException}, {@code UnknownHostException} and
 * {@code SocketTimeoutException} as "not reachable yet", so the very scenario its Javadoc names ("the database is
 * still in crash recovery") is rethrown from the {@code @Initialized} observer: the deployment is aborted, the
 * process stays up with nothing deployed, every URL answers 404 forever and the restart policy never fires. (In
 * the background retry the same state calls {@code System.exit(1)} instead of waiting.) Compose's
 * {@code depends_on: service_healthy} does not help after a host reboot (dockerd restarts containers by their
 * restart policy, ignoring {@code depends_on}).
 *
 * <p>Repro: for the first 8 s the JDBC URL's port answers exactly like a recovering PostgreSQL (SSL refused, then
 * an ErrorResponse {@code FATAL 57P03}); afterwards it forwards to the real test database. Expected: Inkboard
 * keeps retrying (57P03 is transient, like 08) and becomes ready.
 */
class DatabaseInRecoveryAtStartupAdversaryIT {

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Test
    void inkboardBecomesReadyAfterThePostgresStartupPhase() throws Exception {
        TestDatabase database = TestPostgres.freshDatabase("recovery");
        URI real = URI.create(database.plainJdbcUrl().substring("jdbc:".length()));
        Recovering server = new Recovering(real.getHost(), real.getPort());
        String url = "jdbc:postgresql://127.0.0.1:" + server.port() + real.getPath();

        File war = new File(System.getProperty("inkboard.it.war"));
        Path work = Files.createDirectories(Path.of(System.getProperty("inkboard.it.workdir")));
        Path dataDir = Files.createTempDirectory(work, "data-recovery-");
        Map<String, String> properties = Map.of(
                "inkboard.data.dir", dataDir.toAbsolutePath().toString(),
                "inkboard.admin.bootstrap.password", "recovery-db-bootstrap-pw",
                "inkboard.db.url", url,
                "inkboard.db.user", database.user(),
                "inkboard.db.password", database.password());
        Map<String, String> previous = new HashMap<>();
        properties.forEach((k, v) -> {
            String old = System.setProperty(k, v);
            if (old != null) {
                previous.put(k, old);
            }
        });
        Thread recovered = new Thread(() -> {
            try {
                Thread.sleep(8_000);
                server.recovering = false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "recovery-done");
        recovered.setDaemon(true);
        recovered.start();

        Configuration configuration = new Configuration().randomHttpPort();
        configuration.setDir(Files.createTempDirectory(work, "tomee-recovery-").toString());
        configuration.property("tomee.mp.scan", "all");
        Container container = new Container(configuration);
        try {
            String deployFailure = "none";
            try {
                container.deploy("", war, true);
            } catch (Exception | Error e) {
                // what counts is whether the server becomes ready; keep the root cause for the failure message
                Throwable root = e;
                while (root.getCause() != null && root.getCause() != root) {
                    root = root.getCause();
                }
                deployFailure = root.toString();
            }
            assertThat(server.refusedLogins).as("the fake recovering server was asked to log in").isPositive();
            String base = "http://localhost:" + configuration.getHttpPort();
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
            assertThat(status).as("/health/ready after PostgreSQL finished its startup (57P03 is transient); "
                    + "deployment failure: %s", deployFailure)
                    .isEqualTo(200);
        } finally {
            try {
                container.close();
            } finally {
                server.close();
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

    /** Answers logins like a PostgreSQL in startup/recovery while {@link #recovering}, then forwards. */
    private static final class Recovering implements AutoCloseable {
        private final ServerSocket server;
        private final String targetHost;
        private final int targetPort;
        private final List<Socket> sockets = new CopyOnWriteArrayList<>();
        volatile boolean recovering = true;
        volatile int refusedLogins;

        Recovering(String targetHost, int targetPort) throws IOException {
            this.targetHost = targetHost;
            this.targetPort = targetPort;
            server = new ServerSocket();
            server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            Thread acceptor = new Thread(() -> {
                while (!server.isClosed()) {
                    try {
                        Socket client = server.accept();
                        sockets.add(client);
                        if (recovering) {
                            Thread t = new Thread(() -> refuse(client), "recovering-pg");
                            t.setDaemon(true);
                            t.start();
                        } else {
                            Socket upstream = new Socket(targetHost, targetPort);
                            sockets.add(upstream);
                            pump(client.getInputStream(), upstream.getOutputStream());
                            pump(upstream.getInputStream(), client.getOutputStream());
                        }
                    } catch (IOException e) {
                        return;
                    }
                }
            }, "recovering-pg-acceptor");
            acceptor.setDaemon(true);
            acceptor.start();
        }

        int port() {
            return server.getLocalPort();
        }

        private void refuse(Socket client) {
            try (client) {
                DataInputStream in = new DataInputStream(client.getInputStream());
                OutputStream out = client.getOutputStream();
                while (true) {
                    int length = in.readInt();
                    byte[] body = new byte[length - 4];
                    in.readFully(body);
                    int code = ByteBuffer.wrap(body).getInt();
                    if (code == 80877103 || code == 80877104) {
                        out.write('N'); // no SSL / no GSS encryption
                        out.flush();
                        continue;
                    }
                    break; // the StartupMessage
                }
                ByteArrayOutputStream fields = new ByteArrayOutputStream();
                field(fields, 'S', "FATAL");
                field(fields, 'V', "FATAL");
                field(fields, 'C', "57P03");
                field(fields, 'M', "the database system is starting up");
                fields.write(0);
                byte[] payload = fields.toByteArray();
                out.write('E');
                out.write(ByteBuffer.allocate(4).putInt(payload.length + 4).array());
                out.write(payload);
                out.flush();
                refusedLogins++;
            } catch (IOException e) {
                // client gone
            }
        }

        private static void field(ByteArrayOutputStream out, char type, String value) {
            out.write(type);
            out.writeBytes(value.getBytes(StandardCharsets.UTF_8));
            out.write(0);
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
                    // closed
                } finally {
                    try {
                        out.close();
                    } catch (IOException ignored) {
                        // closed
                    }
                }
            }, "recovering-pg-pump");
            t.setDaemon(true);
            t.start();
        }

        @Override
        public void close() throws IOException {
            server.close();
            for (Socket s : new ArrayList<>(sockets)) {
                s.close();
            }
        }
    }
}
