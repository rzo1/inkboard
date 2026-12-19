package dev.inkboard.weather.station;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Immutable, thread-safe view of the MOSMIX station list with nearest-station lookup and the search behind
 * the station picker.
 */
public final class StationCatalog {

    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern NUMERIC_ID = Pattern.compile("\\d{5}");

    private final List<Station> stations;
    private final Map<String, Station> byId;
    private final List<Indexed> index;

    private StationCatalog(List<Station> stations) {
        Map<String, Station> map = new LinkedHashMap<>();
        for (Station s : stations) {
            map.putIfAbsent(s.id(), s);
        }
        this.byId = Map.copyOf(map);
        this.stations = List.copyOf(map.values());
        List<Indexed> idx = new ArrayList<>(this.stations.size());
        for (Station s : this.stations) {
            String folded = fold(s.name());
            idx.add(new Indexed(s, folded, loose(folded), List.of(folded.split(" ")), List.of(loose(folded).split(" "))));
        }
        this.index = List.copyOf(idx);
    }

    /** Catalog of the given stations; for duplicate ids the first one wins. */
    public static StationCatalog of(Collection<Station> stations) {
        return new StationCatalog(List.copyOf(stations));
    }

    /** Parses catalog bytes (see {@link StationCatalogParser}). */
    public static StationCatalog parse(byte[] content) {
        return of(StationCatalogParser.parse(content).stations());
    }

    public int size() {
        return stations.size();
    }

    public boolean isEmpty() {
        return stations.isEmpty();
    }

    /** All stations in file order. */
    public List<Station> stations() {
        return stations;
    }

    /** Station by id, case-insensitive, surrounding blanks ignored. */
    public Optional<Station> byId(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(byId.get(id.strip().toUpperCase(Locale.ROOT)));
    }

    /** The station nearest to the given point (haversine), or empty if the catalog is empty. */
    public Optional<Station> nearest(double latitude, double longitude) {
        return nearest(latitude, longitude, 1).stream().findFirst().map(StationDistance::station);
    }

    /**
     * The {@code limit} stations nearest to the given point, nearest first. Ties (equal distance rounded to
     * whole metres) are broken in favour of 5-digit WMO ids (synoptic main stations), then by id, so the
     * result is deterministic.
     */
    public List<StationDistance> nearest(double latitude, double longitude, int limit) {
        GeoMath.checkCoordinates(latitude, longitude);
        if (limit <= 0) {
            return List.of();
        }
        return stations.stream()
                .map(s -> new StationDistance(s, GeoMath.haversineKm(latitude, longitude, s.latitude(), s.longitude())))
                .sorted(NEAREST_ORDER)
                .limit(limit)
                .toList();
    }

    static final Comparator<StationDistance> NEAREST_ORDER = Comparator
            .comparingLong((StationDistance d) -> Math.round(d.distanceKm() * 1000))
            .thenComparing(d -> NUMERIC_ID.matcher(d.station().id()).matches() ? 0 : 1)
            .thenComparing(d -> d.station().id());

    /**
     * Search for the station picker. Case-insensitive; umlauts match both spellings ("Köln", "Koeln" and
     * "Koln" all find "KOELN-BONN"), other diacritics are ignored, punctuation counts as a word separator.
     * Every word of the query must occur in the name; alternatively the query matches the station id.
     *
     * <p>Ranking: exact id, id prefix, name equals query, name starts with query, every query word starts a
     * name word, every query word occurs anywhere; within a rank by name, then id.
     *
     * @return at most {@code limit} stations, empty for a blank query
     */
    public List<Station> search(String query, int limit) {
        if (query == null || query.isBlank() || limit <= 0) {
            return List.of();
        }
        String rawId = query.strip().toUpperCase(Locale.ROOT);
        String q = fold(query);
        String ql = loose(q);
        List<String> words = q.isEmpty() ? List.of() : List.of(q.split(" "));
        List<String> looseWords = ql.isEmpty() ? List.of() : List.of(ql.split(" "));
        record Hit(Station station, int rank) {
        }
        List<Hit> hits = new ArrayList<>();
        for (Indexed e : index) {
            int rank = Integer.MAX_VALUE;
            String id = e.station.id();
            if (id.equals(rawId)) {
                rank = 0;
            } else if (rawId.length() >= 2 && id.startsWith(rawId)) {
                rank = 1;
            }
            if (!words.isEmpty()) {
                rank = Math.min(rank, nameRank(e.folded, e.words, q, words));
                rank = Math.min(rank, nameRank(e.loose, e.looseWords, ql, looseWords));
            }
            if (rank != Integer.MAX_VALUE) {
                hits.add(new Hit(e.station, rank));
            }
        }
        return hits.stream()
                .sorted(Comparator.comparingInt(Hit::rank)
                        .thenComparing(h -> h.station().name())
                        .thenComparing(h -> h.station().id()))
                .limit(limit)
                .map(Hit::station)
                .toList();
    }

    private static int nameRank(String name, List<String> nameWords, String query, List<String> queryWords) {
        if (name.equals(query)) {
            return 2;
        }
        if (name.startsWith(query)) {
            return 3;
        }
        if (queryWords.stream().allMatch(w -> nameWords.stream().anyMatch(n -> n.startsWith(w)))) {
            return 4;
        }
        if (queryWords.stream().allMatch(name::contains)) {
            return 5;
        }
        return Integer.MAX_VALUE;
    }

    /**
     * Search key: lower case, umlauts expanded (ä→ae, ö→oe, ü→ue, ß→ss), other diacritics removed, every run of
     * non-alphanumerics replaced by one space, trimmed.
     */
    static String fold(String s) {
        String t = Normalizer.normalize(s, Normalizer.Form.NFC).toLowerCase(Locale.ROOT)
                .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss");
        t = MARKS.matcher(Normalizer.normalize(t, Normalizer.Form.NFD)).replaceAll("");
        return NON_ALNUM.matcher(t).replaceAll(" ").strip();
    }

    /** Second key for "umlaut typed without dots": ae→a, oe→o, ue→u on an already folded string. */
    static String loose(String folded) {
        return folded.replace("ae", "a").replace("oe", "o").replace("ue", "u");
    }

    private record Indexed(Station station, String folded, String loose, List<String> words, List<String> looseWords) {
    }
}
