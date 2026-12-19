package dev.inkboard.transit.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonMarker;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.transit.demo.TransitDemoData;
import dev.inkboard.transit.demo.TransitDemoData.Scenario;
import dev.inkboard.transit.widget.DeparturesWidget;
import jakarta.json.Json;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * M5 adversary, round 1: the departures widget must stay inside its bounds <b>without</b> the page clip (the
 * existing widget test clips the graphics before checking the margin). Rendered here without any clip on a canvas
 * with a 40 px margin, for every scenario, style, locale and a range of sizes down to the minimum size.
 *
 * <p>Found: the provider-down state paints 4-12 px one column left of the bounds (x = bounds.x - 1): the warning
 * sign of {@code paintErrorLine}/{@code paintWarning} is a polygon stroked with a 2 px pen centred on x = bounds.x.
 * MINOR (the page clip hides it), opt-in.
 */
class M5WidgetBoundsAdversaryTest {

    private static final Person ANNA = new Person(1, "Anna", "AN", new PersonMarker(3, PersonMarker.Style.SOLID), 0,
            true);
    private static final Person BEN = new Person(2, "Ben", "BE", new PersonMarker(9, PersonMarker.Style.SOLID), 1,
            true);

    @Test
    void nothingIsPaintedOutsideTheBoundsWithoutAClip() {
        List<String> failures = new ArrayList<>();
        int[][] sizes = {{357, 181}, {300, 120}, {482, 238}, {536, 300}, {1072, 181}, {1000, 900}, {357, 700},
                {200, 400}};
        for (Scenario scenario : Scenario.values()) {
            for (String style : List.of("compact", "large")) {
                for (Locale locale : List.of(Locale.GERMANY, Locale.UK)) {
                    for (Instant now : List.of(TransitDemoData.MORNING, TransitDemoData.LATE_MORNING)) {
                        for (int[] size : sizes) {
                            Rectangle bounds = new Rectangle(40, 40, size[0], size[1]);
                            BufferedImage image = new BufferedImage(size[0] + 80, size[1] + 80,
                                    BufferedImage.TYPE_INT_RGB);
                            Graphics2D g = image.createGraphics();
                            g.setColor(Color.WHITE);
                            g.fillRect(0, 0, image.getWidth(), image.getHeight());
                            TextPainter.applyHints(g);
                            RenderContext ctx = RenderContext.builder(new RenderTarget(1072, 1448, 0, 16, locale,
                                    TransitDemoData.ZONE, null, null)).clock(Clock.fixed(now, ZoneOffset.UTC))
                                    .persons(List.of(ANNA, BEN)).build();
                            DeparturesWidget widget = new DeparturesWidget(TransitDemoData.source(scenario));
                            String config = "{\"style\":\"" + style + "\",\"onlyInWindows\":false}";
                            widget.render(g, bounds, widget.configSchema().resolve(
                                    Json.createReader(new StringReader(config)).readObject()), ctx);
                            g.dispose();
                            int outside = 0;
                            for (int y = 0; y < image.getHeight(); y++) {
                                for (int x = 0; x < image.getWidth(); x++) {
                                    if (!bounds.contains(x, y) && (image.getRGB(x, y) & 0xffffff) != 0xffffff) {
                                        outside++;
                                    }
                                }
                            }
                            if (outside > 0) {
                                failures.add(scenario + " " + style + " " + locale + " " + now + " " + size[0] + "x"
                                        + size[1] + ": " + outside + " px outside");
                            }
                        }
                    }
                }
            }
        }
        assertThat(failures).isEmpty();
    }
}
