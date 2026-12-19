package dev.inkboard.core.target;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.GridSize;
import java.util.List;
import org.junit.jupiter.api.Test;

class LayoutMemoryTest {

    private static final List<WidgetData> PORTRAIT = List.of(
            new WidgetData("a", "core.clock", 0, 0, 12, 3, "{}"),
            new WidgetData("b", "core.battery", 9, 15, 3, 1, "{\"x\":1}"));
    private static final List<WidgetData> LANDSCAPE = List.of(
            new WidgetData("a", "core.clock", 0, 0, 12, 3, "{}"),
            new WidgetData("b", "core.battery", 9, 7, 3, 1, "{\"x\":1}"));

    @Test
    void aRememberedLayoutIsRestored() {
        LayoutMemory memory = LayoutMemory.parse(null);
        memory.remember("12x16", PORTRAIT);
        LayoutMemory stored = LayoutMemory.parse(memory.toJson());
        assertThat(stored.restore("12x16", LANDSCAPE)).contains(PORTRAIT);
        assertThat(stored.remembered("12x16", LANDSCAPE)).containsExactlyInAnyOrder("a", "b");
        assertThat(stored.restore("12x8", LANDSCAPE)).isEmpty();
    }

    @Test
    void theRemainingWidgetsGetTheirGeometryBackAndNewOnesKeepTheirs() {
        LayoutMemory memory = LayoutMemory.parse(null);
        memory.remember("12x16", PORTRAIT);
        // clock deleted in landscape, a text widget added there
        WidgetData text = new WidgetData("c", "core.text", 0, 0, 4, 2, "{}");
        List<WidgetData> current = List.of(LANDSCAPE.get(1), text);
        assertThat(memory.restore("12x16", current)).contains(List.of(PORTRAIT.get(1), text));
        assertThat(memory.remembered("12x16", current)).containsExactly("b");
        assertThat(memory.restore("12x16", List.of(text))).isEmpty();
    }

    @Test
    void restoredWidgetsArePinnedWhenOverlapsAreResolved() {
        LayoutMemory memory = LayoutMemory.parse(null);
        memory.remember("12x16", PORTRAIT);
        // the new widget sits where the remembered clock goes back to
        WidgetData text = new WidgetData("c", "core.text", 0, 0, 4, 2, "{}");
        List<WidgetData> current = List.of(text, LANDSCAPE.get(0));
        List<WidgetData> restored = memory.restore("12x16", current).orElseThrow();
        List<WidgetData> fitted = LayoutFitter.fit(restored, 12, 16, type -> new GridSize(1, 1),
                memory.remembered("12x16", current)).orElseThrow();
        assertThat(fitted.get(1)).isEqualTo(PORTRAIT.get(0));
        assertThat(fitted.get(0).y()).isGreaterThanOrEqualTo(3);
        assertThat(WidgetValidator.overlap(fitted.get(0), fitted.get(1))).isFalse();
    }

    @Test
    void typesConfigAndOrderComeFromTheCurrentWidgets() {
        LayoutMemory memory = LayoutMemory.parse(null);
        memory.remember("12x16", PORTRAIT);
        List<WidgetData> current = List.of(new WidgetData("b", "core.battery", 0, 0, 3, 1, "{\"x\":2}"),
                new WidgetData("a", "core.clock", 0, 1, 12, 3, "{\"y\":3}"));
        assertThat(memory.restore("12x16", current)).contains(List.of(
                new WidgetData("b", "core.battery", 9, 15, 3, 1, "{\"x\":2}"),
                new WidgetData("a", "core.clock", 0, 0, 12, 3, "{\"y\":3}")));
    }

    @Test
    void onlyTheMostRecentGridsAreKeptAndGarbageIsIgnored() {
        LayoutMemory memory = LayoutMemory.parse("not json");
        for (int rows = 1; rows <= LayoutMemory.MAX_GRIDS + 1; rows++) {
            memory.remember(LayoutMemory.key(12, rows + 10), PORTRAIT);
        }
        LayoutMemory stored = LayoutMemory.parse(memory.toJson());
        assertThat(stored.restore("12x11", PORTRAIT)).isEmpty();
        assertThat(stored.restore("12x15", PORTRAIT)).contains(PORTRAIT);
        assertThat(LayoutMemory.parse("{\"12x16\":[{\"id\":1}]}").restore("12x16", PORTRAIT)).isEmpty();
    }
}
