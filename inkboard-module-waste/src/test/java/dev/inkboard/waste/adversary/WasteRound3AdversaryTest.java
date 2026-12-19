package dev.inkboard.waste.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.waste.config.TypeSetting;
import dev.inkboard.waste.demo.WasteDemoData;
import dev.inkboard.waste.ical.ParsedFeed;
import dev.inkboard.waste.ical.PickupExpander;
import dev.inkboard.waste.store.FetchState;
import dev.inkboard.waste.store.StoredPickup;
import dev.inkboard.waste.store.SubscriptionView;
import dev.inkboard.waste.testsupport.Fixtures;
import dev.inkboard.waste.type.WasteRule;
import dev.inkboard.waste.type.WasteType;
import dev.inkboard.waste.widget.Highlight;
import dev.inkboard.waste.widget.UpcomingPickups;
import dev.inkboard.waste.widget.WasteData;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Adversary round 3 (waste): the "put it out" banner still gives wrong instructions.
 *
 * <p>Round 2 restricted the banner to "kerbside" types, but the type is decided by a keyword found anywhere in the
 * summary, so a drop-off point or bring bank that names a kerbside material is still a kerbside pickup: the module's
 * own fixture {@code musterstadt.ics} has {@code SUMMARY:Glas\, Depotcontainer} (a public bottle bank) on
 * 2026-12-22, and on Monday 2026-12-21 from 15:00 the widget says "Heute Abend rausstellen: Glas". The same holds for
 * the gallery's own demo event "Glascontainer-Leerung" and for recycling-centre / green-waste-site events that name
 * what they accept ("Wertstoffhof: Annahme Grünschnitt", "Grüngutplatz geöffnet"): round 1 kept "Wertstoffhof
 * geöffnet" out of the yellow bag, but "Wertstoffhof Annahme Grünschnitt" still becomes a kerbside green-waste
 * pickup. Nobody puts glass or green waste on the street for a bring bank or an opening day.
 */
class WasteRound3AdversaryTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 21);
    private static final Instant FETCHED = Instant.parse("2026-12-21T05:00:00Z");

    private static WasteData data(List<StoredPickup> pickups) {
        FetchState state = new FetchState(null, null, FETCHED, FETCHED, null, null, null, 0, FETCHED,
                TODAY.minusDays(7), TODAY.plusDays(400), BERLIN.getId(), pickups.size(), pickups.size(), 0,
                List.of());
        return new WasteData(List.of(new SubscriptionView(1, "Musterstadt", true, 24, 0, state)), pickups, List.of(),
                false, WasteRule.DEFAULTS, Map.<WasteType, TypeSetting>of());
    }

    /** The banner at 18:00 on {@code today}, as the widget computes it with the default times. */
    private static Optional<Highlight> eveningBanner(WasteData data, LocalDate today) {
        List<UpcomingPickups.Day> days = UpcomingPickups.days(data, today, today.plusDays(20), Set.of(),
                Locale.GERMAN);
        return Highlight.at(days, LocalDateTime.of(today, LocalTime.of(18, 0)), LocalTime.of(15, 0),
                LocalTime.of(9, 0));
    }

    /** The module's own fixture: "Glas, Depotcontainer" (a bottle bank) on 2026-12-22 is nothing to put out. */
    @Test
    void theFixturesBottleBankRaisesNoPutOutBanner() throws Exception {
        ParsedFeed feed = PickupExpander.parse(Fixtures.text("musterstadt.ics"), TODAY.minusDays(7),
                TODAY.plusDays(400), BERLIN);
        List<StoredPickup> pickups = feed.pickups().stream()
                .map(pickup -> new StoredPickup(1, pickup.date(), pickup.summary())).toList();
        assertThat(pickups).as("fixture precondition")
                .anySatisfy(pickup -> assertThat(pickup.summary()).isEqualTo("Glas, Depotcontainer"))
                .anySatisfy(pickup -> assertThat(pickup.date()).isEqualTo(TODAY.plusDays(1)));
        Optional<Highlight> banner = eveningBanner(data(pickups), TODAY);
        assertThat(banner.map(h -> h.day().labels()).orElse(""))
                .as("'Heute Abend rausstellen' on Monday evening before the bottle-bank date").doesNotContain("Glas");
    }

    /** Drop-off points and opening days that name a kerbside material are no kerbside pickup. */
    @ParameterizedTest
    @ValueSource(strings = {"Glascontainer-Leerung", "Glas, Depotcontainer", "Wertstoffhof: Annahme Grünschnitt",
            "Grüngutplatz geöffnet", "Grünschnitt-Sammelplatz geöffnet"})
    void aDropOffPointRaisesNoPutOutBanner(String summary) {
        Optional<Highlight> banner = eveningBanner(data(List.of(new StoredPickup(1, TODAY.plusDays(1), summary))),
                TODAY);
        assertThat(banner.map(h -> h.day().labels()).orElse(""))
                .as("'put it out' banner the evening before '" + summary + "'").isEmpty();
    }

    /** The gallery's demo data: the evening before its "Glascontainer-Leerung" says nothing about glass. */
    @Test
    void theDemoBottleBankEmptyingRaisesNoPutOutBanner() {
        WasteData demo = WasteDemoData.data(TODAY, FETCHED);
        LocalDate glass = demo.pickups().stream().filter(p -> p.summary().equals("Glascontainer-Leerung"))
                .map(StoredPickup::date).filter(date -> date.isAfter(TODAY.plusDays(1))).findFirst().orElseThrow();
        Optional<Highlight> banner = eveningBanner(demo, glass.minusDays(1));
        assertThat(banner.map(h -> h.day().labels()).orElse(""))
                .as("banner on " + glass.minusDays(1) + " before the demo's bottle-bank emptying")
                .doesNotContain("Glas");
    }
}
