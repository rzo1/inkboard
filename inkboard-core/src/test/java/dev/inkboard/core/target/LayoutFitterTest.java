package dev.inkboard.core.target;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.GridSize;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class LayoutFitterTest {

    private static final Function<String, GridSize> MIN = type -> "big".equals(type) ? new GridSize(4, 4)
            : new GridSize(1, 1);

    private static WidgetData widget(String id, String type, int x, int y, int w, int h) {
        return new WidgetData(id, type, x, y, w, h, "{}");
    }

    @Test
    void widgetsInsideTheGridStayWhereTheyAre() {
        List<WidgetData> widgets = List.of(widget("a", "t", 0, 0, 12, 4), widget("b", "t", 0, 4, 6, 4));

        assertThat(LayoutFitter.fit(widgets, 12, 9, MIN)).contains(widgets);
    }

    @Test
    void portraitToLandscapeMovesAndShrinksWithoutOverlaps() {
        // the default portrait page: clock 0..4, note 4..6, battery at row 15
        List<WidgetData> widgets = List.of(widget("clock", "t", 0, 0, 12, 4), widget("note", "t", 0, 4, 12, 2),
                widget("battery", "t", 0, 15, 4, 1), widget("tall", "t", 6, 6, 6, 10));

        List<WidgetData> fitted = LayoutFitter.fit(widgets, 12, 9, MIN).orElseThrow();

        assertThat(fitted).extracting(WidgetData::id).containsExactly("clock", "note", "battery", "tall");
        for (WidgetData widget : fitted) {
            assertThat(LayoutFitter.inside(widget, 12, 9)).as(widget.id()).isTrue();
            for (WidgetData other : fitted) {
                if (other != widget) {
                    assertThat(WidgetValidator.overlap(widget, other)).as(widget.id() + "/" + other.id()).isFalse();
                }
            }
        }
        assertThat(fitted.get(0)).isEqualTo(widgets.get(0));
        assertThat(fitted.get(3).h()).isEqualTo(3);
    }

    @Test
    void whatCannotBePlacedFailsTheWholePage() {
        List<WidgetData> full = List.of(widget("a", "big", 0, 0, 12, 8), widget("b", "big", 0, 8, 12, 8));
        assertThat(LayoutFitter.fit(full, 12, 9, MIN)).isEmpty();
        assertThat(LayoutFitter.fit(List.of(widget("c", "big", 0, 0, 4, 6)), 12, 3, MIN)).as("below min size")
                .isEmpty();
    }
}
