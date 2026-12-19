package dev.inkboard.weather.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.http.FetchResult;
import dev.inkboard.weather.http.LoopbackFetchers;
import dev.inkboard.weather.http.OutboundHttpFetcher;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Adversary M3 round 1, BLOCKER: every conditional refresh against the real DWD fails.
 *
 * <p>opendata.dwd.de speaks HTTP/2 and {@code JdkHttpFetcher}'s client uses the JDK default version (HTTP/2). For
 * every non-200 status, {@code LimitedBodySubscriber.onSubscribe} cancels the body subscription at once. On HTTP/2
 * that resets the stream and the exchange fails with {@code IOException: Stream N cancelled} instead of returning
 * the 304. Observed live on {@code scripts/run-local.sh} (fresh data dir, real DWD): first GET 200, every later
 * conditional GET: {@code ForecastCache - Forecast refresh for station Q246 failed ... java.io.IOException: Stream 3
 * cancelled} (and {@code Stream 5 cancelled} for the next one). The forecast is STALE, the status page shows an
 * error, retries every 15 min also fail, and the data only updates when DWD publishes a new run (200): the footer's
 * "Wetter 3 h alt" marker is on for roughly half of every 6-hour run cycle with a perfectly working network.
 *
 * <p>The tests and the stubs only use HTTP/1.1 ({@code com.sun.net.httpserver} ignores the h2c upgrade), so the
 * suite never saw it. This test answers the conditional request with a minimal HTTP/2 (h2c upgrade) server on the
 * loopback interface: {@code :status 304} in one HEADERS frame with END_STREAM, exactly what a 304 over HTTP/2 is.
 */
class Http2NotModifiedAdversaryTest {

    private ServerSocket server;
    private Thread thread;
    private final AtomicReference<Throwable> serverError = new AtomicReference<>();

    @BeforeEach
    void startH2cServer() throws IOException {
        server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        thread = new Thread(this::serve, "h2c-304");
        thread.setDaemon(true);
        thread.start();
    }

    @AfterEach
    void stop() throws Exception {
        server.close();
        thread.join(2000);
    }

    @Test
    void a304OverHttp2IsNotModifiedAndNotAFailure() throws Exception {
        URI uri = URI.create("http://127.0.0.1:" + server.getLocalPort() + "/mosmix/Q246/kml/MOSMIX_L_LATEST_Q246.kmz");
        try (OutboundHttpFetcher fetcher = LoopbackFetchers.create()) {
            FetchResult result = fetcher.fetch(uri, new CacheValidators("\"q246-2026120615\"", null));
            assertThat(result).isInstanceOf(FetchResult.NotModified.class);
        }
        assertThat(serverError.get()).isNull();
    }

    private void serve() {
        try (Socket socket = server.accept()) {
            socket.setSoTimeout(10_000);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            String request = readHttp1Head(in);
            if (!request.toLowerCase().contains("upgrade: h2c")) {
                // the client did not try HTTP/2: answer HTTP/1.1 (then this test cannot show the defect)
                out.write("HTTP/1.1 304 Not Modified\r\nETag: \"x\"\r\nContent-Length: 0\r\n\r\n"
                        .getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }
            out.write(("HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: h2c\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            frame(out, 0x4, 0x0, 0, new byte[0]); // server SETTINGS
            out.flush();
            DataInputStream data = new DataInputStream(in);
            byte[] preface = new byte[24];
            data.readFully(preface);
            boolean answered = false;
            while (true) {
                int length = (data.readUnsignedByte() << 16) | (data.readUnsignedByte() << 8) | data.readUnsignedByte();
                int type = data.readUnsignedByte();
                int flags = data.readUnsignedByte();
                data.readInt();
                data.readFully(new byte[length]);
                if (type == 0x4 && (flags & 0x1) == 0) {
                    frame(out, 0x4, 0x1, 0, new byte[0]); // SETTINGS ACK
                    if (!answered) {
                        // response to the upgraded request (stream 1): ":status 304" = HPACK static index 11
                        frame(out, 0x1, 0x5, 1, new byte[] {(byte) 0x8b});
                        answered = true;
                    }
                    out.flush();
                }
            }
        } catch (IOException e) {
            // client closed the connection or the server socket was closed
        } catch (RuntimeException e) {
            serverError.set(e);
        }
    }

    private static String readHttp1Head(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int matched = 0;
        byte[] end = {'\r', '\n', '\r', '\n'};
        while (matched < 4) {
            int b = in.read();
            if (b < 0) {
                throw new IOException("eof");
            }
            head.write(b);
            matched = b == end[matched] ? matched + 1 : (b == '\r' ? 1 : 0);
        }
        return head.toString(StandardCharsets.US_ASCII);
    }

    private static void frame(OutputStream out, int type, int flags, int stream, byte[] payload) throws IOException {
        out.write(new byte[] {(byte) (payload.length >>> 16), (byte) (payload.length >>> 8), (byte) payload.length,
                (byte) type, (byte) flags, (byte) (stream >>> 24), (byte) (stream >>> 16), (byte) (stream >>> 8),
                (byte) stream});
        out.write(payload);
    }
}
