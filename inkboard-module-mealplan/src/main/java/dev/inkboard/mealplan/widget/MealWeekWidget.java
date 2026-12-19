package dev.inkboard.mealplan.widget;

import dev.inkboard.mealplan.domain.MealSlot;
import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigField;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.config.FieldType;
import dev.inkboard.spi.render.RenderContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Widget {@code mealplan.week}: the meal plan of the current week (Monday to Sunday) or of the next
 * seven days, days as rows and the chosen slots as columns. "Today" and the week are taken in the
 * target's time zone at the render instant of the context.
 *
 * <p>Configuration ({@link #configSchema()}): {@code slots} (empty = all active slots; the options are
 * the slots in the database), {@code range} ({@code current-week} / {@code next-7-days}),
 * {@code highlightToday}, {@code hideEmptyDays}, {@code showTitle}, {@code style}
 * ({@code auto|table|list}) and {@code maxTextLength} (grapheme clusters per meal, 0 = unlimited).
 *
 * <p>The data is read from the local database at render time; the widget reports that instant as the
 * time of its data (source {@value #SOURCE_ID}), so it is never marked stale. If the read fails the
 * exception reaches the core, which draws its error box in place of the widget.
 */
@ApplicationScoped
public class MealWeekWidget implements WidgetType {

    public static final String ID = "mealplan.week";
    /** Data-source id of the footer's stale check. */
    public static final String SOURCE_ID = "mealplan.entries";
    /** The data is read live from the database; one day is only an upper bound for the stale check. */
    static final Duration EXPECTED_MAX_AGE = Duration.ofDays(1);

    static final String RANGE_CURRENT_WEEK = "current-week";
    static final String RANGE_NEXT_7_DAYS = "next-7-days";

    private static final Logger LOG = LogManager.getLogger(MealWeekWidget.class);

    private MealWidgetData data;

    /** For the CDI proxy only. */
    protected MealWeekWidget() {
    }

    @Inject
    public MealWeekWidget(MealWidgetData data) {
        this.data = data;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return MealPlanMessages.text("widget.week.name");
    }

    /** The slot options come from the database; if it cannot be read, the field has no options. */
    @Override
    public ConfigSchema configSchema() {
        List<MealSlot> slots;
        try {
            slots = data.slots();
        } catch (RuntimeException e) {
            LOG.warn("Meal slots could not be read for the widget configuration: {}", e.toString());
            slots = List.of();
        }
        List<ConfigOption> options = new ArrayList<>();
        for (MealSlot slot : slots) {
            LocalizedText label = LocalizedText.of(slot.name().de(), slot.name().en());
            if (!slot.active()) {
                label = LocalizedText.of(Map.of(
                        "de", MealPlanMessages.get(java.util.Locale.GERMAN, "config.slots.inactive", slot.name().de()),
                        "en", MealPlanMessages.get(java.util.Locale.ENGLISH, "config.slots.inactive", slot.name().en())));
            }
            options.add(new ConfigOption(slot.id(), label));
        }
        return ConfigSchema.builder()
                .field(new ConfigField("slots", FieldType.MULTI_SELECT, MealPlanMessages.text("config.slots"),
                        MealPlanMessages.text("config.slots.help"), Json.createArrayBuilder().build(), false, options,
                        null, null, ConfigField.DEFAULT_TEXT_LENGTH))
                .select("range", MealPlanMessages.text("config.range"), RANGE_CURRENT_WEEK, List.of(
                        new ConfigOption(RANGE_CURRENT_WEEK, MealPlanMessages.text("config.range.currentWeek")),
                        new ConfigOption(RANGE_NEXT_7_DAYS, MealPlanMessages.text("config.range.next7Days"))))
                .bool("highlightToday", MealPlanMessages.text("config.highlightToday"), true)
                .bool("hideEmptyDays", MealPlanMessages.text("config.hideEmptyDays"), false)
                .bool("showTitle", MealPlanMessages.text("config.showTitle"), true)
                .select("style", MealPlanMessages.text("config.style"), "auto", List.of(
                        new ConfigOption("auto", MealPlanMessages.text("config.style.auto")),
                        new ConfigOption("table", MealPlanMessages.text("config.style.table")),
                        new ConfigOption("list", MealPlanMessages.text("config.style.list"))))
                .integer("maxTextLength", MealPlanMessages.text("config.maxTextLength"),
                        MealWidgetConfig.DEFAULT_MAX_TEXT_LENGTH, 0, MealWidgetConfig.MAX_MAX_TEXT_LENGTH)
                .build();
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(3, 3);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(12, 7);
    }

    @Override
    public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
        MealWidgetConfig widgetConfig = toConfig(config);
        Instant now = ctx.clock().instant();
        MealWidgetView view = data.view(widgetConfig, now, ctx.zone(), ctx.locale());
        ctx.reportData(SOURCE_ID, MealPlanMessages.text("render.source"), now, EXPECTED_MAX_AGE);
        MealWeekPainter.paint(g, bounds, view, widgetConfig.range(),
                MealWeekPainter.Style.parse(config.getString("style", "auto")), config.getBoolean("showTitle", true),
                ctx);
    }

    /** The domain configuration of a resolved widget configuration (every field present and valid). */
    static MealWidgetConfig toConfig(JsonObject config) {
        List<String> slots = config.containsKey("slots")
                ? config.getJsonArray("slots").getValuesAs(JsonString.class).stream().map(JsonString::getString).toList()
                : List.of();
        MealWidgetRange range = RANGE_NEXT_7_DAYS.equals(config.getString("range", RANGE_CURRENT_WEEK))
                ? MealWidgetRange.NEXT_7_DAYS : MealWidgetRange.CURRENT_WEEK;
        int maxText = config.containsKey("maxTextLength") ? config.getJsonNumber("maxTextLength").intValue()
                : MealWidgetConfig.DEFAULT_MAX_TEXT_LENGTH;
        return new MealWidgetConfig(slots, range, config.getBoolean("highlightToday", true),
                config.getBoolean("hideEmptyDays", false), maxText);
    }
}
