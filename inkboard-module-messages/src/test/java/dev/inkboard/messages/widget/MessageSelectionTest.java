package dev.inkboard.messages.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.messages.doc.Align;
import dev.inkboard.messages.doc.Paragraph;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.doc.Run;
import dev.inkboard.messages.schedule.Schedule;
import dev.inkboard.messages.store.Message;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Eligibility, selection modes and rotation of the message widget. */
class MessageSelectionTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final Instant MONDAY_7 = Instant.parse("2026-12-07T06:30:00Z"); // 07:30 Berlin

    static Message message(String id, String text, List<String> tags, Schedule schedule, boolean enabled) {
        return new Message(id, "Titel " + id, RichDocument.of(Paragraph.of(Align.LEFT, Run.plain(text))), enabled,
                tags, schedule, 1, Instant.EPOCH, Instant.EPOCH);
    }

    static MessageWidgetConfig config(String json) {
        JsonObject resolved = MessageWidget.schema(List.of(), List.of()).resolve(
                Json.createReader(new java.io.StringReader(json)).readObject());
        // resolve drops option values unknown to an empty schema: put message/tags back for the test
        JsonObject raw = Json.createReader(new java.io.StringReader(json)).readObject();
        var builder = Json.createObjectBuilder(resolved);
        if (raw.containsKey("message")) {
            builder.add("message", raw.get("message"));
        }
        if (raw.containsKey("tags")) {
            builder.add("tags", raw.get("tags"));
        }
        return MessageWidgetConfig.of(builder.build());
    }

    private final Message morning = message("a", "Guten Morgen", List.of("morgen"),
            new Schedule(null, null, Set.of(), 6 * 60, 9 * 60), true);
    private final Message always = message("b", "Hallo", List.of("gruss"), Schedule.ALWAYS, true);
    private final Message disabled = message("c", "Aus", List.of("gruss"), Schedule.ALWAYS, false);
    private final Message blank = message("d", " ", List.of(), Schedule.ALWAYS, true);
    private final Message christmas = message("e", "Frohe Weihnachten", List.of("gruss"),
            new Schedule(LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 26), Set.of(), null, null), true);
    private final List<Message> all = List.of(morning, always, disabled, blank, christmas);

    @Test
    void onlyEnabledNonBlankMessagesWithAnActiveScheduleAreEligible() {
        assertThat(MessageSelection.eligible(all, config("{}"), MONDAY_7, BERLIN)).containsExactly(morning, always);
        // 10:00 Berlin: the morning window is over
        assertThat(MessageSelection.eligible(all, config("{}"), Instant.parse("2026-12-07T09:00:00Z"), BERLIN))
                .containsExactly(always);
        assertThat(MessageSelection.eligible(all, config("{}"), Instant.parse("2026-12-24T09:00:00Z"), BERLIN))
                .containsExactly(always, christmas);
    }

    @Test
    void selectionModes() {
        assertThat(MessageSelection.eligible(all, config("{\"mode\":\"fixed\",\"message\":\"b\"}"), MONDAY_7, BERLIN))
                .containsExactly(always);
        assertThat(MessageSelection.eligible(all, config("{\"mode\":\"fixed\",\"message\":\"c\"}"), MONDAY_7, BERLIN))
                .isEmpty();
        assertThat(MessageSelection.eligible(all, config("{\"mode\":\"tags\",\"tags\":[\"morgen\"]}"), MONDAY_7, BERLIN))
                .containsExactly(morning);
        assertThat(MessageSelection.eligible(all, config("{\"mode\":\"tags\",\"tags\":[]}"), MONDAY_7, BERLIN))
                .containsExactly(morning, always);
    }

    @Test
    void dailyRotationIsStableForADayAndMovesOnTheNext() {
        List<Message> two = List.of(morning, always);
        MessageWidgetConfig daily = config("{\"rotation\":\"day\"}");
        LocalDate day = LocalDate.of(2026, 12, 7);
        Message today = MessageSelection.pick(two, daily, day, 99, "k").orElseThrow();
        assertThat(MessageSelection.pick(two, daily, day, 3, "k")).contains(today);
        assertThat(MessageSelection.pick(two, daily, day.plusDays(1), 3, "k").orElseThrow()).isNotEqualTo(today);
    }

    @Test
    void randomRotationIsFixedPerDayAndVaries() {
        List<Message> five = List.of(message("1", "1", List.of(), Schedule.ALWAYS, true),
                message("2", "2", List.of(), Schedule.ALWAYS, true), message("3", "3", List.of(), Schedule.ALWAYS, true),
                message("4", "4", List.of(), Schedule.ALWAYS, true), message("5", "5", List.of(), Schedule.ALWAYS, true));
        MessageWidgetConfig random = config("{\"rotation\":\"random\"}");
        Set<String> seen = new HashSet<>();
        for (int d = 0; d < 30; d++) {
            LocalDate day = LocalDate.of(2026, 12, 1).plusDays(d);
            Message first = MessageSelection.pick(five, random, day, 0, "key").orElseThrow();
            assertThat(MessageSelection.pick(five, random, day, 7, "key")).contains(first);
            seen.add(first.id());
        }
        assertThat(seen).hasSizeGreaterThanOrEqualTo(4);
        // a fixed function: these values are pinned, so they do not change with the JVM
        assertThat(MessageSelection.mix(0)).isEqualTo(0L);
        assertThat(MessageSelection.mix(1)).isEqualTo(0x5692161D100B05E5L);
    }

    @Test
    void refreshRotationFollowsTheCounter() {
        List<Message> two = List.of(morning, always);
        MessageWidgetConfig refresh = config("{\"rotation\":\"refresh\"}");
        LocalDate day = LocalDate.of(2026, 12, 7);
        assertThat(MessageSelection.pick(two, refresh, day, 0, "k")).contains(morning);
        assertThat(MessageSelection.pick(two, refresh, day, 1, "k")).contains(always);
        assertThat(MessageSelection.pick(two, refresh, day, 2, "k")).contains(morning);
        assertThat(MessageSelection.pick(List.of(), refresh, day, 2, "k")).isEmpty();
    }

    @Test
    void theRefreshCounterAdvancesOnDeviceFetchesOnly() {
        RefreshCounter counter = new RefreshCounter();
        Instant t0 = Instant.parse("2026-12-07T06:30:00Z");
        // preview before any fetch
        assertThat(counter.next("k", preview("A", t0))).isZero();
        // first device fetch: the first message
        assertThat(counter.next("k", device("A", t0))).isZero();
        // previews right after, even with last seen = render time (the old heuristic): unchanged
        assertThat(counter.next("k", preview("A", t0.plusSeconds(30)))).isZero();
        assertThat(counter.next("k", context("A", t0.plusSeconds(60), t0.plusSeconds(60), false))).isZero();
        // the next fetch five minutes later
        Instant t1 = t0.plusSeconds(300);
        assertThat(counter.next("k", device("A", t1))).isEqualTo(1);
        // a preview shows what the device shows now
        assertThat(counter.next("k", preview("A", t1.plusSeconds(10)))).isEqualTo(1);
        // the same fetch instant again (two identical widgets on the page): no second step
        assertThat(counter.next("k", device("A", t1))).isEqualTo(1);
        Instant t2 = t1.plusSeconds(300);
        assertThat(counter.next("k", device("A", t2))).isEqualTo(2);
        // another widget has its own counter
        assertThat(counter.next("other", device("A", t2))).isZero();
    }

    @Test
    void eachTargetHasItsOwnRotation() {
        RefreshCounter counter = new RefreshCounter();
        Instant t = Instant.parse("2026-12-07T06:00:00Z");
        List<Long> a = new java.util.ArrayList<>();
        for (int fetch = 0; fetch < 4; fetch++) {
            a.add(counter.next("k", device("A", t)));
            counter.next("k", device("B", t.plusSeconds(60)));
            t = t.plusSeconds(300);
        }
        assertThat(a).containsExactly(0L, 1L, 2L, 3L);
        assertThat(counter.next("k", preview("B", t))).isEqualTo(3);
    }

    @Test
    void previewsNeitherCreateNorEvictState() {
        RefreshCounter counter = new RefreshCounter();
        Instant t = Instant.parse("2026-12-07T06:00:00Z");
        counter.next("k", device("A", t));
        counter.next("k", device("A", t.plusSeconds(300)));
        for (int i = 0; i < RefreshCounter.MAX_TARGETS * 2; i++) {
            assertThat(counter.next("k", preview("preview-" + i, t))).isZero();
        }
        assertThat(counter.targetCount()).isEqualTo(1);
        assertThat(counter.next("k", preview("A", t.plusSeconds(400)))).isEqualTo(1);
        // device fetches of many targets stay bounded
        for (int i = 0; i < RefreshCounter.MAX_TARGETS + 10; i++) {
            counter.next("k", device("T" + i, t));
        }
        assertThat(counter.targetCount()).isEqualTo(RefreshCounter.MAX_TARGETS);
    }

    private static RenderContext device(String target, Instant now) {
        return context(target, now, now, true);
    }

    private static RenderContext preview(String target, Instant now) {
        return context(target, now, null, false);
    }

    private static RenderContext context(String target, Instant now, Instant lastSeen, boolean device) {
        return RenderContext.builder(new RenderTarget(1072, 1448, 0, 16, Locale.GERMANY, BERLIN, null, null))
                .targetId(target).deviceRender(device)
                .clock(Clock.fixed(now, ZoneOffset.UTC)).lastSeen(lastSeen).build();
    }
}
