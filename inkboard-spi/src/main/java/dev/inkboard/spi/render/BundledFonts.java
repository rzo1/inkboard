package dev.inkboard.spi.render;

import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/**
 * The font bundled with Inkboard: Atkinson Hyperlegible (Regular and Bold), SIL Open Font License
 * 1.1, see {@code THIRD_PARTY.md} and {@code dev/inkboard/spi/fonts/OFL.txt}.
 *
 * <p>Lives in the SPI jar so that every module can render with the real font in its own unit
 * tests without depending on the core.
 */
public final class BundledFonts implements Fonts {

    /** Family name of the bundled font. */
    public static final String FAMILY = "Atkinson Hyperlegible";

    private static final String RESOURCES = "/dev/inkboard/spi/fonts/";
    private static final BundledFonts INSTANCE = new BundledFonts();

    private final Font regular;
    private final Font bold;

    private BundledFonts() {
        regular = load("AtkinsonHyperlegible-Regular.ttf");
        bold = load("AtkinsonHyperlegible-Bold.ttf");
    }

    /** The fonts, loaded once from the jar. */
    public static BundledFonts get() {
        return INSTANCE;
    }

    private static Font load(String file) {
        try (InputStream in = BundledFonts.class.getResourceAsStream(RESOURCES + file)) {
            if (in == null) {
                throw new IllegalStateException("Bundled font not found: " + RESOURCES + file);
            }
            return Font.createFont(Font.TRUETYPE_FONT, in);
        } catch (FontFormatException e) {
            throw new IllegalStateException("Bundled font is not a valid TrueType font: " + file, e);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read bundled font " + file, e);
        }
    }

    /**
     * Registers both faces with the graphics environment of this JVM (called once at startup), so
     * they can also be found by family name.
     *
     * @return true if at least one face was newly registered
     */
    public boolean register() {
        GraphicsEnvironment environment = GraphicsEnvironment.getLocalGraphicsEnvironment();
        boolean first = environment.registerFont(regular);
        boolean second = environment.registerFont(bold);
        return first || second;
    }

    @Override
    public Font regular(float size) {
        return regular.deriveFont(size);
    }

    @Override
    public Font bold(float size) {
        return bold.deriveFont(size);
    }
}
