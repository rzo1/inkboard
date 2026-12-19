package dev.inkboard.weather.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.weather.warnings.WarningSet;
import dev.inkboard.weather.widget.WarningsData;
import dev.inkboard.weather.widget.WeatherWarningsWidget;
import jakarta.json.Json;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.time.Duration;
import java.time.ZoneId;
import dev.inkboard.weather.warnings.Warning;
import dev.inkboard.weather.warnings.WarningGroup;
import dev.inkboard.weather.warnings.WarningKind;
import dev.inkboard.weather.warnings.LocationKey;
import dev.inkboard.weather.warnings.WarningMerger;
import dev.inkboard.weather.warnings.WarningsCache;
import dev.inkboard.weather.warnings.WarningsState;
import dev.inkboard.weather.warnings.WarningTexts;
import dev.inkboard.weather.warnings.WarningsParseException;
import dev.inkboard.weather.warnings.WarningsParser;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Adversary round 1 of the DWD weather warnings (feat/warnings). */
class WarningsAdversaryR1Test {

    private static final Instant SENT = Instant.parse("2026-12-08T06:00:00Z");

    private static Warning preliminary(String id, String hazard, String group, String onset, String expires,
            Instant sent) {
        // The shape of the builder's own fixture (wfs_demo_levels.json): EVENT is the generic
        // "VORABINFORMATION UNWETTER", the hazard is only in the headline.
        return new Warning(id, "40", "VORABINFORMATION UNWETTER", WarningGroup.of(group, "VORABINFORMATION UNWETTER"),
                WarningKind.PRELIMINARY, 1, "Amtliche VORABINFORMATION UNWETTER vor " + hazard, "", "", sent,
                Instant.parse(onset), Instant.parse(expires), "Lauffen am Neckar", 808125056L);
    }

    /**
     * In a large storm DWD issues several Vorabinformationen at once (e.g. "vor ORKANBÖEN" and
     * "vor HEFTIGEM STARKREGEN") for overlapping periods. They share kind, level and EVENT, so the merge key
     * ({@code kind|level|event}) treats them as one split warning: one hazard disappears from the display.
     */
    @Test
    void preliminaryInformationsForDifferentHazardsAreNotMergedIntoOne() {
        Warning gusts = preliminary("a", "ORKANBÖEN", "WIND", "2026-12-09T10:00:00Z", "2026-12-09T22:00:00Z", SENT);
        Warning rain = preliminary("b", "HEFTIGEM STARKREGEN", "RAIN", "2026-12-09T12:00:00Z",
                "2026-12-10T06:00:00Z", SENT.plusSeconds(600));

        List<Warning> merged = WarningMerger.merge(List.of(gusts, rain));

        assertThat(merged).as("two different announced hazards stay two warnings").hasSize(2);
        assertThat(merged).extracting(Warning::headline).containsExactlyInAnyOrder(gusts.headline(),
                rain.headline());
    }

    /**
     * A deeply nested JSON body (8 MiB are allowed by the fetcher) must end in a parse error, never in a
     * {@link StackOverflowError}: the scheduler task only catches RuntimeException and LinkageError, and an Error
     * escaping a {@code scheduleWithFixedDelay} task cancels all later ticks (no more warnings until a restart).
     */
    @Test
    void deeplyNestedJsonIsAParseErrorNotAStackOverflow() {
        byte[] body = "[".repeat(200_000).getBytes(StandardCharsets.US_ASCII);
        assertThatThrownBy(() -> WarningsParser.parse(body)).isInstanceOf(WarningsParseException.class);
    }

    /**
     * DWD's preliminary headlines name the hazard in the dative ("vor SCHWEREM GEWITTER", "vor HEFTIGEM
     * STARKREGEN"). The extracted hazard misses the catalog and falls back to German sentence case, so the English
     * Kindle shows "Schwerem gewitter" (and the German one a lower-case noun in the wrong case).
     */
    @Test
    void preliminaryHazardInTheDativeIsTranslated() {
        Warning thunder = preliminary("c", "SCHWEREM GEWITTER", "THUNDERSTORM", "2026-12-09T10:00:00Z",
                "2026-12-09T22:00:00Z", SENT);
        assertThat(WarningTexts.event(thunder, Locale.ENGLISH)).isEqualTo("Severe thunderstorm");
        assertThat(WarningTexts.event(thunder, Locale.GERMAN)).isEqualTo("Schweres Gewitter");
    }

    /**
     * The fetch path parses an untrusted body; a {@link StackOverflowError} from the JSON reader (see
     * {@link #deeplyNestedJsonIsAParseErrorNotAStackOverflow}) escapes {@code WarningsCache.refresh} (it only catches
     * IOException and RuntimeException) and then {@code WarningsScheduler.tickSafely} (RuntimeException and
     * LinkageError): the periodic task dies for good. A failed fetch must be recorded as a failure instead.
     */
    @Test
    void aStackOverflowWhileFetchingIsRecordedAsAFailure() {
        WarningsCache cache = new WarningsCache(location -> {
            throw new StackOverflowError();
        }, null, Clock.fixed(SENT, ZoneOffset.UTC));
        WarningsState state = cache.refresh(new LocationKey(49.07, 9.15));
        assertThat(state.lastError()).isNotNull();
    }

    /**
     * The widget's own stale marker is "⚠ Stand HH:MM" without a date. Data from yesterday or two days ago at the
     * same clock time renders identically ("Stand 13:30"), which reads as fresh; the marker must tell the age or day.
     */
    @Test
    void theStaleMarkerTellsYesterdayFromTwoDaysAgo() {
        Instant now = Instant.parse("2026-12-08T12:30:00Z");
        Warning open = new Warning("x", null, "FROST", WarningGroup.FROST, WarningKind.WARNING, 1,
                "Amtliche WARNUNG vor FROST", "", "", now.minus(Duration.ofDays(3)), now.minus(Duration.ofDays(3)),
                null, "Lauffen am Neckar", 808125056L);
        byte[] yesterday = renderStale(new WarningSet(now.minus(Duration.ofDays(1)), List.of(open)), now);
        byte[] twoDaysAgo = renderStale(new WarningSet(now.minus(Duration.ofDays(2)), List.of(open)), now);
        assertThat(twoDaysAgo).as("data of two days ago looks exactly like data of yesterday")
                .isNotEqualTo(yesterday);
    }

    private static byte[] renderStale(WarningSet set, Instant now) {
        WeatherWarningsWidget widget = new WeatherWarningsWidget(ctx -> WarningsData.of(WarningsState.of(set),
                Duration.ofMinutes(30)));
        RenderTarget target = new RenderTarget(1072, 1448, 0, 16, Locale.GERMANY, ZoneId.of("Europe/Berlin"), 49.07,
                9.15);
        RenderContext ctx = RenderContext.builder(target).targetId("t").clock(Clock.fixed(now, ZoneOffset.UTC))
                .build();
        Rectangle bounds = new Rectangle(0, 0, 536, 300);
        BufferedImage canvas = new BufferedImage(bounds.width, bounds.height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setColor(ctx.palette().white());
            g.fillRect(0, 0, bounds.width, bounds.height);
            TextPainter.applyHints(g);
            widget.render(g, bounds, widget.configSchema().resolve(Json.createObjectBuilder().build()), ctx);
        } finally {
            g.dispose();
        }
        return ((DataBufferByte) canvas.getRaster().getDataBuffer()).getData().clone();
    }
}
