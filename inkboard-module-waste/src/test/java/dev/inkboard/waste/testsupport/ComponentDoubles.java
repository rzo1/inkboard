package dev.inkboard.waste.testsupport;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.spi.render.WidgetPreviews;
import dev.inkboard.spi.security.SecretCipher;
import dev.inkboard.spi.settings.SettingsStore;
import dev.inkboard.spi.status.DataSourceStatus;
import jakarta.annotation.Resource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import jakarta.json.JsonObject;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;

/**
 * Stand-ins for what the core provides in production (JDBC helper, clock, secret cipher, settings, status registry,
 * widget previews) for the module's ApplicationComposer tests. The schema: the module's real Flyway migrations.
 */
public final class ComponentDoubles {

    private ComponentDoubles() {
    }

    /** JDBC helper on the container's JTA DataSource, after migrating the schema once. */
    @ApplicationScoped
    public static class Infrastructure {

        @Resource(name = "jdbc/inkboard")
        private DataSource managed;

        @Resource(name = "jdbc/inkboardNonJta")
        private DataSource unmanaged;

        private volatile boolean migrated;

        public synchronized void migrate() {
            if (migrated) {
                return;
            }
            Flyway.configure().dataSource(unmanaged).locations("classpath:db/migration/waste")
                    .table("flyway_schema_history_waste").baselineOnMigrate(true).baselineVersion("0").load()
                    .migrate();
            migrated = true;
        }

        @Produces
        @Dependent
        public Jdbc jdbc() {
            migrate();
            return new Jdbc(managed);
        }
    }

    /** A settable clock. */
    @ApplicationScoped
    public static class TestClock extends Clock {

        private volatile Instant now = Instant.parse("2026-12-14T09:00:00Z");

        public void set(Instant instant) {
            now = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** Reversible, recognizable "encryption" ({@code enc:} + Base64). */
    @ApplicationScoped
    public static class FakeCipher implements SecretCipher {

        @Override
        public String encrypt(String plaintext) {
            return "enc:" + Base64.getEncoder().encodeToString(plaintext.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public String decrypt(String encrypted) {
            return new String(Base64.getDecoder().decode(encrypted.substring(4)), StandardCharsets.UTF_8);
        }
    }

    @ApplicationScoped
    public static class MemorySettings implements SettingsStore {

        private final Map<String, String> values = new ConcurrentHashMap<>();

        @Override
        public Optional<String> get(String key) {
            return Optional.ofNullable(values.get(key));
        }

        @Override
        public void put(String key, String value) {
            values.put(key, value);
        }

        @Override
        public void remove(String key) {
            values.remove(key);
        }

        @Override
        public Map<String, String> withPrefix(String prefix) {
            Map<String, String> result = new TreeMap<>();
            values.forEach((key, value) -> {
                if (key.startsWith(prefix)) {
                    result.put(key, value);
                }
            });
            return result;
        }

        @Override
        public void putSecret(String key, String plaintext) {
            values.put(key, plaintext);
        }

        @Override
        public Optional<String> getSecret(String key) {
            return get(key);
        }
    }

    /** Records the status calls: source id to the last "ok"/"failed: message". */
    @ApplicationScoped
    public static class RecordingStatus implements DataSourceStatus {

        private final Map<String, String> last = Collections.synchronizedMap(new LinkedHashMap<>());

        private final Map<String, Instant> next = Collections.synchronizedMap(new LinkedHashMap<>());

        public Map<String, String> last() {
            return last;
        }

        /** The reported next attempts (like the core registry: only for sources that have an entry). */
        public Map<String, Instant> next() {
            return next;
        }

        @Override
        public void recordNextAttempt(String sourceId, Instant at) {
            if (last.containsKey(sourceId)) {
                next.put(sourceId, at);
            }
        }

        @Override
        public void recordSuccess(String sourceId, LocalizedText label, Instant at) {
            last.put(sourceId, "ok");
        }

        @Override
        public void recordFailure(String sourceId, LocalizedText label, Instant at, String message) {
            last.put(sourceId, "failed: " + message);
        }

        @Override
        public void remove(String sourceId) {
            last.remove(sourceId);
            next.remove(sourceId);
        }
    }

    /** Renders the widget alone into a 1072-wide grid cell size (the core does the same with its pipeline). */
    @ApplicationScoped
    public static class SimplePreviews implements WidgetPreviews {

        @Override
        public byte[] widgetPng(WidgetType type, JsonObject config, int w, int h, String targetId, Locale locale,
                Instant at) {
            int width = 1072 * w / 12;
            int height = 1448 / 16 * h;
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
            Graphics2D g = image.createGraphics();
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, width, height);
            TextPainter.applyHints(g);
            RenderContext ctx = RenderContext.builder(new RenderTarget(1072, 1448, 0, 16,
                    locale == null ? Locale.GERMAN : locale, ZoneId.of("Europe/Berlin"), null, null))
                    .clock(Clock.fixed(at == null ? Instant.now() : at, ZoneOffset.UTC)).build();
            type.render(g, new Rectangle(0, 0, width, height),
                    type.configSchema().resolve(config == null ? jakarta.json.JsonValue.EMPTY_JSON_OBJECT : config),
                    ctx);
            g.dispose();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try {
                ImageIO.write(image, "png", out);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return out.toByteArray();
        }
    }
}
