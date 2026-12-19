package dev.inkboard.waste.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.waste.config.TypeSetting;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Adversary round 2 (waste).
 *
 * <p>1. The evening banner says "Heute Abend rausstellen: …" for every pickup day, whatever the type. Hazardous
 * waste (Schadstoffmobil / Giftmobil) is handed in in person at a collection stop and must never be put out on the
 * street, and a "Sonstiges" event such as "Wertstoffhof geöffnet" (the recycling centre's opening hours, part of the
 * module's own fixture musterstadt.ics) is no pickup at all. Round 1 only moved "Wertstoffhof" from "Gelber Sack" to
 * "Sonstiges"; the banner now reads "Heute Abend rausstellen: Wertstoffhof geöffnet".
 *
 * <p>2. The round-1 fix replaced the keyword "Wertstoff" with "Wertstoffe"/"Wertstofftonne"/"Wertstoffsack", which
 * no longer matches the hyphenated/spaced spellings ("Wertstoff-Tonne", "Wertstoff Tonne"), because normalization
 * turns the hyphen into a space and the keyword has none: a regression for real yellow-bin summaries.
 */
class WasteRound2AdversaryTest {

    private static final WasteClassifier DEFAULTS = new WasteClassifier(WasteRule.DEFAULTS);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 19);

    private static Optional<Highlight> bannerTheEveningBefore(String summary) {
        Instant fetched = Instant.parse("2026-12-19T05:00:00Z");
        FetchState state = new FetchState(null, null, fetched, fetched, null, null, null, 0, fetched,
                TODAY.minusDays(7), TODAY.plusDays(400), "Europe/Berlin", 1, 1, 0, List.of());
        WasteData data = new WasteData(List.of(new SubscriptionView(1, "Musterstadt", true, 24, 0, state)),
                List.of(new StoredPickup(1, TODAY.plusDays(1), summary)), List.of(), false, WasteRule.DEFAULTS,
                Map.<WasteType, TypeSetting>of());
        List<UpcomingPickups.Day> days = UpcomingPickups.days(data, TODAY, TODAY.plusDays(7), Set.of(),
                Locale.GERMAN);
        return Highlight.at(days, LocalDateTime.of(TODAY, LocalTime.of(18, 0)), LocalTime.of(15, 0),
                LocalTime.of(9, 0));
    }

    /** Hazardous waste is never put out on the kerb: no "Heute Abend rausstellen: Schadstoffe". */
    @ParameterizedTest
    @ValueSource(strings = {"Schadstoffmobil", "Giftmobil", "Problemstoffsammlung"})
    void hazardousWasteIsNeverToldToBePutOut(String summary) {
        assertThat(bannerTheEveningBefore(summary).map(h -> h.day().labels()).orElse(""))
                .as("'put it out' banner the evening before '" + summary + "'").isEmpty();
    }

    /** A recycling-centre opening day (Sonstiges, from the module's own fixture) is no pickup to put out. */
    @ParameterizedTest
    @ValueSource(strings = {"Wertstoffhof geöffnet", "Wertstoffhof Sonderöffnung"})
    void aRecyclingCentreOpeningRaisesNoPutOutBanner(String summary) {
        assertThat(bannerTheEveningBefore(summary).map(h -> h.day().labels()).orElse(""))
                .as("'put it out' banner the evening before '" + summary + "'").isEmpty();
    }

    /** Regression of the round-1 fix: the spaced/hyphenated recycling-bin spellings are packaging. */
    @ParameterizedTest
    @ValueSource(strings = {"Wertstoff-Tonne", "Wertstoff Tonne", "Wertstoff-Sack", "Leerung Wertstoff-Tonne"})
    void hyphenatedRecyclingBinIsStillPackaging(String summary) {
        assertThat(DEFAULTS.types(summary)).as(summary).contains(WasteType.PACKAGING);
    }
}
