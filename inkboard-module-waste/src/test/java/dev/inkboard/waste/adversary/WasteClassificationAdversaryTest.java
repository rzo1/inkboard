package dev.inkboard.waste.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.waste.config.TypeSetting;
import dev.inkboard.waste.demo.WasteDemoData;
import dev.inkboard.waste.store.FetchState;
import dev.inkboard.waste.store.StoredPickup;
import dev.inkboard.waste.store.SubscriptionView;
import dev.inkboard.waste.type.WasteClassifier;
import dev.inkboard.waste.type.WasteRule;
import dev.inkboard.waste.type.WasteType;
import dev.inkboard.waste.widget.Highlight;
import dev.inkboard.waste.widget.UpcomingPickups;
import dev.inkboard.waste.widget.WasteData;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Adversary round 1 (waste): the default keyword rules turn recycling-centre events into yellow-bag pickups, and
 * the "umlaut-insensitive" matching misses summaries whose umlauts were simply dropped.
 */
class WasteClassificationAdversaryTest {

    private static final WasteClassifier DEFAULTS = new WasteClassifier(WasteRule.DEFAULTS);

    /**
     * "Wertstoffhof" (recycling centre) is not a kerbside pickup of the yellow bag, but the default keyword
     * "Wertstoff" matches it as a substring. The module's own fixture (musterstadt.ics: "Wertstoffhof geöffnet")
     * and demo data ("Wertstoffhof Sonderöffnung", rendered as "Gelber Sack" in the committed gallery) contain
     * exactly such events.
     */
    @ParameterizedTest
    @ValueSource(strings = {"Wertstoffhof geöffnet", "Wertstoffhof Sonderöffnung", "Wertstoffhof geschlossen",
            "Öffnungszeiten Wertstoffhof"})
    void aRecyclingCentreEventIsNoYellowBagPickup(String summary) {
        assertThat(DEFAULTS.types(summary)).as(summary).doesNotContain(WasteType.PACKAGING);
    }

    /** Real yellow-bag / recycling-bin summaries must stay packaging (guard for the fix). */
    @ParameterizedTest
    @ValueSource(strings = {"Wertstofftonne", "Wertstoffe", "Gelber Sack", "Gelbe Tonne / Wertstoffe"})
    void realPackagingSummariesStayPackaging(String summary) {
        assertThat(DEFAULTS.types(summary)).as(summary).contains(WasteType.PACKAGING);
    }

    /**
     * The visible consequence: the evening before "Wertstoffhof geöffnet" the widget's banner says
     * "Heute Abend rausstellen: Gelber Sack".
     */
    @Test
    void theEveningBeforeARecyclingCentreOpeningNoBannerTellsToPutOutTheYellowBag() {
        LocalDate today = LocalDate.of(2026, 12, 19);
        Instant fetched = Instant.parse("2026-12-19T05:00:00Z");
        FetchState state = new FetchState(null, null, fetched, fetched, null, null, null, 0, fetched,
                today.minusDays(7), today.plusDays(400), "Europe/Berlin", 1, 1, 0, List.of());
        WasteData data = new WasteData(List.of(new SubscriptionView(1, "Musterstadt", true, 24, 0, state)),
                List.of(new StoredPickup(1, today.plusDays(1), "Wertstoffhof geöffnet")), List.of(), false,
                WasteRule.DEFAULTS, Map.<WasteType, TypeSetting>of());
        List<UpcomingPickups.Day> days = UpcomingPickups.days(data, today, today.plusDays(7), Set.of(),
                Locale.GERMAN);
        Optional<Highlight> banner = Highlight.at(days, LocalDateTime.of(today, LocalTime.of(18, 0)),
                LocalTime.of(15, 0), LocalTime.of(9, 0));
        assertThat(banner.map(h -> h.day().labels()).orElse(""))
                .as("banner text the evening before 'Wertstoffhof geöffnet'").doesNotContain("Gelber Sack");
    }

    /** The demo data that feeds the committed gallery shows its recycling-centre day as "Gelber Sack". */
    @Test
    void theGalleryDemoDoesNotShowTheRecyclingCentreAsYellowBag() {
        LocalDate today = LocalDate.of(2026, 12, 9);
        WasteData data = WasteDemoData.data(today, Instant.parse("2026-12-09T05:00:00Z"));
        LocalDate recyclingCentre = today.plusDays(12); // "Wertstoffhof Sonderöffnung" in WasteDemoData
        List<UpcomingPickups.Day> days = UpcomingPickups.days(data, recyclingCentre, recyclingCentre, Set.of(),
                Locale.GERMAN);
        assertThat(days).flatExtracting(UpcomingPickups.Day::items).extracting(UpcomingPickups.Item::type)
                .doesNotContain(WasteType.PACKAGING);
    }

    /**
     * Spec: matching is "case/umlaut-insensitive". ASCII exports often drop the dots instead of writing "ue";
     * "Sperrmull" / "Grunschnitt" / "Grungut" / "Hackselgut" end up as "Sonstiges".
     */
    @ParameterizedTest
    @ValueSource(strings = {"Sperrmull|BULKY", "Grunschnitt|GREEN", "Grungut|GREEN", "Hackselgut|GREEN"})
    void summariesWithDroppedUmlautDotsStillMatch(String row) {
        String[] parts = row.split("\\|");
        assertThat(DEFAULTS.types(parts[0])).as(parts[0]).contains(WasteType.valueOf(parts[1]));
    }
}
