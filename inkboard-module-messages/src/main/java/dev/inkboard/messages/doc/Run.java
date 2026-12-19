package dev.inkboard.messages.doc;

import java.util.Objects;

/**
 * A piece of text with one style. {@code \n} inside the text is a line break within the paragraph.
 *
 * @param text      normalized text (see {@link DocumentText}), never empty
 * @param bold      bold face
 * @param italic    italic (synthesized by the renderer)
 * @param underline underlined
 * @param size      relative size
 */
public record Run(String text, boolean bold, boolean italic, boolean underline, TextSize size) {

    public Run {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(size, "size");
        if (text.isEmpty()) {
            throw new IllegalArgumentException("A run needs text");
        }
    }

    public static Run plain(String text) {
        return new Run(text, false, false, false, TextSize.M);
    }

    /** True if both runs look the same (everything but the text is equal). */
    public boolean sameStyle(Run other) {
        return bold == other.bold && italic == other.italic && underline == other.underline && size == other.size;
    }

    public Run withText(String value) {
        return new Run(value, bold, italic, underline, size);
    }
}
