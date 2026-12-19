package dev.inkboard.messages.doc;

import java.util.List;
import java.util.Objects;

/**
 * A paragraph: styled runs, an alignment, and whether it is a bullet list item. No runs: an empty
 * line.
 */
public record Paragraph(Align align, boolean bullet, List<Run> runs) {

    public Paragraph {
        Objects.requireNonNull(align, "align");
        runs = List.copyOf(runs);
    }

    public static Paragraph of(Align align, Run... runs) {
        return new Paragraph(align, false, List.of(runs));
    }

    public static Paragraph bullet(Run... runs) {
        return new Paragraph(Align.LEFT, true, List.of(runs));
    }

    /** The text of all runs. */
    public String text() {
        StringBuilder text = new StringBuilder();
        runs.forEach(run -> text.append(run.text()));
        return text.toString();
    }

    public Paragraph withAlign(Align value) {
        return new Paragraph(value, bullet, runs);
    }
}
