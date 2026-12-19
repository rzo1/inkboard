package dev.inkboard.weather.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.weather.warnings.Warning;
import dev.inkboard.weather.warnings.WarningGroup;
import dev.inkboard.weather.warnings.WarningKind;
import dev.inkboard.weather.warnings.WarningSet;
import dev.inkboard.weather.warnings.WarningTexts;
import dev.inkboard.weather.warnings.WarningsState;
import dev.inkboard.weather.widget.WarningsData;
import dev.inkboard.weather.widget.WeatherWarningsWidget;
import jakarta.json.Json;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Adversary round 3 of the DWD weather warnings (feat/warnings-fix2). */
class WarningsAdversaryR3Test {

    /** Tuesday 8 December 2026, 13:30 in Berlin. */
    private static final Instant NOW = Instant.parse("2026-12-08T12:30:00Z");
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    /** The default widget size (6 x 6 cells) on the reference Kindle (1072 x 1448). */
    private static final Rectangle DEFAULT_WIDGET = new Rectangle(0, 0, 536, 540);

    private static RenderContext ctx(Locale locale) {
        RenderTarget target = new RenderTarget(1072, 1448, 0, 16, locale, BERLIN, 49.07, 9.15);
        return RenderContext.builder(target).targetId("t").clock(Clock.fixed(NOW, ZoneOffset.UTC)).build();
    }

    private static Warning warning(String event, int level) {
        return new Warning("id-" + event, null, event, WarningGroup.of(null, event), WarningKind.WARNING, level,
                "Amtliche UNWETTERWARNUNG vor " + event, "", "", NOW, NOW.minusSeconds(1800),
                NOW.plusSeconds(4 * 3600), "Lauffen am Neckar", 808125056L);
    }

    private static BufferedImage render(Warning warning, Rectangle bounds, String config, Locale locale) {
        WarningSet set = new WarningSet(NOW.minusSeconds(60), List.of(warning));
        WeatherWarningsWidget widget = new WeatherWarningsWidget(
                c -> WarningsData.of(WarningsState.of(set), Duration.ofMinutes(30)));
        BufferedImage image = new BufferedImage(bounds.x + bounds.width, bounds.y + bounds.height,
                BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, image.getWidth(), image.getHeight());
            TextPainter.applyHints(g);
            g.setClip(bounds);
            try (var reader = Json.createReader(new StringReader(config))) {
                widget.render(g, new Rectangle(bounds), widget.configSchema().resolve(reader.readObject()),
                        ctx(locale));
            }
        } finally {
            g.dispose();
        }
        return image;
    }

    /**
     * Height in pixels of the white text drawn on the black level-3 banner of the first box, between the icon and
     * the level badge (x from 25 % to 75 % of the width): the rows of the banner are those whose pixel just inside
     * the left frame is black.
     */
    private static int bannerTextHeight(BufferedImage image, Rectangle bounds) {
        int probeX = bounds.x + 12; // widget padding 6 + frame 4 + 2: inside the banner, left of the icon
        int top = -1;
        int bottom = -1;
        for (int y = bounds.y; y < bounds.y + bounds.height; y++) {
            boolean black = image.getRaster().getSample(probeX, y, 0) < 60;
            if (black && top < 0) {
                top = y;
            } else if (!black && top >= 0) {
                bottom = y;
                break;
            }
        }
        assertThat(top).as("a black banner is drawn").isNotNegative();
        int first = -1;
        int last = -1;
        for (int y = top; y < bottom; y++) {
            for (int x = bounds.x + bounds.width / 4; x < bounds.x + bounds.width * 3 / 4; x++) {
                if (image.getRaster().getSample(x, y, 0) > 160) {
                    if (first < 0) {
                        first = y;
                    }
                    last = y;
                    break;
                }
            }
        }
        return first < 0 ? 0 : last - first + 1;
    }

    /**
     * The most common Unwetter of a summer storm is "SCHWERES GEWITTER mit ORKANBÖEN, HEFTIGEM STARKREGEN und
     * HAGEL" (DWD EC 46, level 3) and its level-4 siblings. The title of the large box is a single line that only
     * shrinks (down to 8 px) and then ellipsizes, so in the default 6 x 6 widget on the Kindle the name of the most
     * severe warnings is drawn about a third as tall as "Sturmböen": unreadable across the room exactly when it
     * matters. Expected: the title wraps onto a second line (or the box grows) before it shrinks below a readable
     * size.
     */
    @Test
    void theTitleOfASevereThunderstormWarningStaysReadableInTheDefaultWidget() {
        for (Locale locale : List.of(Locale.GERMANY, Locale.UK)) {
            int shortTitle = bannerTextHeight(render(warning("ORKANARTIGE BÖEN", 3), DEFAULT_WIDGET, "{}", locale),
                    DEFAULT_WIDGET);
            String event = "SCHWERES GEWITTER mit ORKANBÖEN, HEFTIGEM STARKREGEN und HAGEL";
            int longTitle = bannerTextHeight(render(warning(event, 3), DEFAULT_WIDGET, "{}", locale), DEFAULT_WIDGET);
            assertThat(longTitle).as("text height of '%s' vs. %d px of 'Orkanartige Böen' (%s)",
                    WarningTexts.event(warning(event, 3), locale), shortTitle, locale)
                    .isGreaterThanOrEqualTo(shortTitle * 6 / 10);
        }
    }

    /**
     * On the night the clocks go back, a one-hour warning 02:30 CEST - 02:30 CET (00:30-01:30 UTC) is shown as
     * "So 02:30 – 02:30", which reads as an empty or broken period. Expected: the two times are told apart (e.g.
     * "02:30 – 02:30 MEZ" or with the zone abbreviation when the offset differs).
     */
    @Test
    void aPeriodInTheRepeatedHourIsNotShownAsZeroLength() {
        Warning fog = new Warning("fog", null, "NEBEL", WarningGroup.FOG, WarningKind.WARNING, 1, "", "", "", NOW,
                Instant.parse("2026-10-25T00:30:00Z"), Instant.parse("2026-10-25T01:30:00Z"), "", null);
        String period = WarningTexts.period(fog, BERLIN, Locale.GERMAN);
        String[] ends = period.split(" – ");
        assertThat(ends[1]).as(period).isNotEqualTo(ends[0].substring(ends[0].indexOf(' ') + 1));
    }
}
