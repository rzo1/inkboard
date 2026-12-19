package dev.inkboard.core.widget;

import dev.inkboard.core.render.CoreMessages;
import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.json.JsonObject;
import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.List;

/** Text/note: free text, wrapped to the widget's width; lines that do not fit end with an ellipsis. */
@ApplicationScoped
public class TextWidget implements WidgetType {

    public static final String ID = "core.text";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return CoreMessages.text("widget.text.name");
    }

    @Override
    public ConfigSchema configSchema() {
        return ConfigSchema.builder()
                .textarea("text", CoreMessages.text("widget.text.text"), "")
                .select("size", CoreMessages.text("widget.text.size"), "medium", List.of(
                        new ConfigOption("small", CoreMessages.text("widget.text.size.small")),
                        new ConfigOption("medium", CoreMessages.text("widget.text.size.medium")),
                        new ConfigOption("large", CoreMessages.text("widget.text.size.large")),
                        new ConfigOption("xlarge", CoreMessages.text("widget.text.size.xlarge"))))
                .select("align", CoreMessages.text("widget.text.align"), "left", CoreMessages.alignOptions())
                .bool("bold", CoreMessages.text("widget.text.bold"), false)
                .bool("border", CoreMessages.text("widget.text.border"), false)
                .build();
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(2, 1);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(6, 2);
    }

    @Override
    public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
        Rectangle area = new Rectangle(bounds);
        if (config.getBoolean("border")) {
            int line = ctx.px(3);
            g.setColor(ctx.palette().dark());
            g.setStroke(new BasicStroke(line));
            g.drawRect(bounds.x + line / 2, bounds.y + line / 2, bounds.width - line, bounds.height - line);
            int pad = ctx.px(16);
            area = new Rectangle(bounds.x + pad, bounds.y + pad, bounds.width - 2 * pad, bounds.height - 2 * pad);
        }
        String text = config.getString("text");
        if (text.isBlank() || area.width < 4 || area.height < 4) {
            return;
        }
        float size = ctx.px(switch (config.getString("size")) {
            case "small" -> 26;
            case "large" -> 48;
            case "xlarge" -> 72;
            default -> 34;
        });
        g.setFont(config.getBoolean("bold") ? ctx.fonts().bold(size) : ctx.fonts().regular(size));
        g.setColor(ctx.palette().black());
        // as the font can draw it: missing letters as "?", ♥ ★ ☀ ✓ ... as vector symbols (drawLines draws them)
        String shown = TextPainter.displayable(text.strip(), g.getFont());
        TextPainter.drawLines(g, TextPainter.wrap(shown, g.getFontMetrics(), area.width), area,
                CoreMessages.align(config.getString("align")));
    }
}
