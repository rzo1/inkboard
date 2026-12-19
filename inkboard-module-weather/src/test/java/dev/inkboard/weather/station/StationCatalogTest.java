package dev.inkboard.weather.station;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import dev.inkboard.weather.TestFixtures;
import java.util.List;
import org.junit.jupiter.api.Test;

class StationCatalogTest {

    private final StationCatalog catalog = TestFixtures.catalog();

    @Test
    void nearestStationToBerlinMitteIsABerlinStation() {
        List<StationDistance> nearest = catalog.nearest(52.52, 13.405, 3);

        assertThat(nearest.getFirst().station().id()).isEqualTo("10389");
        assertThat(nearest.getFirst().station().name()).startsWith("BERLIN");
        assertThat(nearest.getFirst().distanceKm()).isLessThan(2);
        assertThat(nearest).extracting(d -> d.station().name()).allMatch(n -> n.startsWith("BERLIN"));
        assertThat(catalog.nearest(52.52, 13.405)).contains(nearest.getFirst().station());
    }

    @Test
    void nearestStationToLauffenAmNeckar() {
        List<StationDistance> nearest = catalog.nearest(49.07, 9.15, 3);

        assertThat(nearest.getFirst().station().id()).isEqualTo("Q246");
        assertThat(nearest.getFirst().station().name()).isEqualTo("NECKARWESTHEIM KKW");
        assertThat(nearest.getFirst().distanceKm()).isCloseTo(4.25, within(0.05));
        assertThat(nearest).extracting(d -> d.station().id()).containsExactly("Q246", "N1401", "P0248");
        assertThat(nearest).isSortedAccordingTo(StationCatalog.NEAREST_ORDER);
    }

    @Test
    void tieBreakPrefersWmoIdsThenLowerIds() {
        StationCatalog ties = StationCatalog.of(List.of(
                new Station("Z999", "B", 50.0, 10.0, 0),
                new Station("A111", "C", 50.0, 10.0, 0),
                new Station("10999", "A", 50.0, 10.0, 0),
                new Station("10111", "D", 51.0, 10.0, 0)));

        assertThat(ties.nearest(50.0, 10.0, 4)).extracting(d -> d.station().id())
                .containsExactly("10999", "A111", "Z999", "10111");
        // equal distances on opposite sides of the query point
        StationCatalog mirrored = StationCatalog.of(List.of(
                new Station("Q002", "EAST", 50.0, 10.1, 0),
                new Station("Q001", "WEST", 50.0, 9.9, 0)));
        assertThat(mirrored.nearest(50.0, 10.0)).get().extracting(Station::id).isEqualTo("Q001");
    }

    @Test
    void nearestOnEmptyCatalogAndInvalidInput() {
        StationCatalog empty = StationCatalog.of(List.of());
        assertThat(empty.nearest(50, 10)).isEmpty();
        assertThat(empty.isEmpty()).isTrue();
        assertThat(catalog.nearest(50, 10, 0)).isEmpty();
        assertThatThrownBy(() -> catalog.nearest(91, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.nearest(Double.NaN, 10)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void byIdIsCaseInsensitive() {
        assertThat(catalog.byId(" q246 ")).get().extracting(Station::name).isEqualTo("NECKARWESTHEIM KKW");
        assertThat(catalog.byId("NOPE")).isEmpty();
        assertThat(catalog.byId(null)).isEmpty();
    }

    @Test
    void searchIsCaseAndUmlautInsensitive() {
        // the catalog spells some umlauts out (BOENNIGHEIM) and writes others as Latin-1 (MÜNSINGEN)
        assertThat(ids(catalog.search("Bönnigheim", 5))).contains("N1401");
        assertThat(ids(catalog.search("boennigheim", 5))).contains("N1401");
        assertThat(ids(catalog.search("Bonnigheim", 5))).contains("N1401");
        assertThat(ids(catalog.search("münsingen", 5))).contains("Q671");
        assertThat(ids(catalog.search("MUENSINGEN", 5))).contains("Q671");
        assertThat(ids(catalog.search("Munsingen", 5))).contains("Q671");
        assertThat(ids(catalog.search("Weißenfels", 5))).contains("N9610");
        assertThat(ids(catalog.search("weissenfels", 5))).contains("N9610");
    }

    @Test
    void searchMatchesWordsAndRanksPrefixMatchesFirst() {
        List<Station> berlin = catalog.search("berlin", 50);
        assertThat(berlin).hasSizeGreaterThanOrEqualTo(5);
        assertThat(berlin).allMatch(s -> s.name().contains("BERLIN"));

        // all words must occur; punctuation is a separator
        assertThat(catalog.search("Berlin Tegel", 10)).extracting(Station::id).containsExactlyInAnyOrder("10382", "X104");
        assertThat(catalog.search("tegel berlin", 10)).extracting(Station::id).containsExactlyInAnyOrder("10382", "X104");

        // "Neckar" starts a word in "NECKARWESTHEIM KKW" and occurs inside others
        List<Station> neckar = catalog.search("neckar", 50);
        assertThat(neckar).isNotEmpty();
        assertThat(neckar.getFirst().name()).startsWith("NECKAR");
    }

    @Test
    void searchById() {
        assertThat(catalog.search("q246", 5)).first().extracting(Station::id).isEqualTo("Q246");
        assertThat(catalog.search("10389", 5)).first().extracting(Station::id).isEqualTo("10389");
        assertThat(ids(catalog.search("1038", 10))).contains("10381", "10382", "10384", "10385", "10389");
    }

    @Test
    void searchEdgeCases() {
        assertThat(catalog.search("", 5)).isEmpty();
        assertThat(catalog.search("   ", 5)).isEmpty();
        assertThat(catalog.search(null, 5)).isEmpty();
        assertThat(catalog.search("berlin", 0)).isEmpty();
        assertThat(catalog.search("berlin", 2)).hasSize(2);
        assertThat(catalog.search("xyzzy-no-such-station", 5)).isEmpty();
    }

    @Test
    void fold() {
        assertThat(StationCatalog.fold("Köln/Bonn  (Flughafen)")).isEqualTo("koeln bonn flughafen");
        assertThat(StationCatalog.fold("Straße")).isEqualTo("strasse");
        assertThat(StationCatalog.fold("SÃO JOSÉ")).isEqualTo("sao jose");
        // decomposed umlaut (u + combining diaeresis) folds like the precomposed one
        assertThat(StationCatalog.fold("München")).isEqualTo("muenchen");
        assertThat(StationCatalog.loose("koeln muenchen")).isEqualTo("koln munchen");
    }

    private static List<String> ids(List<Station> stations) {
        return stations.stream().map(Station::id).toList();
    }
}
