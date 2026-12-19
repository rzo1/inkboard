package dev.inkboard.transit.model;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Client-side filter for departures. Every non-empty criterion must match (AND); within a criterion any value
 * may match (OR). An empty filter matches everything.
 *
 * <ul>
 *   <li>{@code lines}: line number or line name, compared case-insensitively and ignoring blanks
 *       ("MEX 12" matches "MEX12").</li>
 *   <li>{@code products}: normalized product classes.</li>
 *   <li>Direction (one criterion; any of the three may match):
 *     <ul>
 *       <li>{@code destinationContains}: substring of the final destination (case- and umlaut-insensitive:
 *           "Tuebingen" matches "Tübingen");</li>
 *       <li>{@code destinationStopIds}: exact destination stop id;</li>
 *       <li>{@code viaContains}: substring of the destination <em>or</em> of a stop still ahead
 *           ({@link Departure#via()}). Only providers that report the stops ahead fill {@code via}: DB OpenBoards
 *           (via stops of the further route) and VVS (route text, when the current stop appears in it). EFA-BW
 *           reports none; there "towards Heilbronn" for a MEX18 to Osterburken can only be expressed with the
 *           platform filter.</li>
 *     </ul></li>
 *   <li>{@code platforms}: short platform name ("2", "Hp2") or stop point id ({@code de:08125:1438:2:Hp2}).
 *       The <b>planned</b> platform decides when it is known, because the platform stands for the direction:
 *       a southbound train moved from platform 3 to 2 must not appear on the "platform 2 = towards Heilbronn"
 *       board. A configured stop point id is compared by its last segment (the platform) and its stop area, against
 *       the planned platform as well, so both forms behave the same ({@link PlatformKey}). The current platform is
 *       only used when no planned platform is known. The board still shows the change marker
 *       ({@link Departure#platformChanged()}).</li>
 * </ul>
 */
public record DepartureFilter(
        Set<String> lines,
        Set<ProductClass> products,
        Set<String> destinationContains,
        Set<String> destinationStopIds,
        Set<String> platforms,
        Set<String> viaContains) {

    public static final DepartureFilter NONE =
            new DepartureFilter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of());

    public DepartureFilter {
        lines = clean(lines);
        products = products == null ? Set.of() : Set.copyOf(products);
        destinationContains = clean(destinationContains);
        destinationStopIds = clean(destinationStopIds);
        platforms = clean(platforms);
        viaContains = clean(viaContains);
    }

    /** Without via filter. */
    public DepartureFilter(Set<String> lines, Set<ProductClass> products, Set<String> destinationContains,
                           Set<String> destinationStopIds, Set<String> platforms) {
        this(lines, products, destinationContains, destinationStopIds, platforms, Set.of());
    }

    public boolean isEmpty() {
        return lines.isEmpty() && products.isEmpty() && destinationContains.isEmpty()
                && destinationStopIds.isEmpty() && platforms.isEmpty() && viaContains.isEmpty();
    }

    public boolean matches(Departure d) {
        return matchesLine(d) && matchesProduct(d) && matchesDirection(d) && matchesPlatform(d);
    }

    private boolean matchesLine(Departure d) {
        if (lines.isEmpty()) {
            return true;
        }
        String number = compact(d.lineNumber());
        String name = compact(d.lineName());
        for (String l : lines) {
            String wanted = compact(l);
            if (wanted.equals(number) || wanted.equals(name)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesProduct(Departure d) {
        return products.isEmpty() || products.contains(d.product());
    }

    private boolean matchesDirection(Departure d) {
        if (destinationContains.isEmpty() && destinationStopIds.isEmpty() && viaContains.isEmpty()) {
            return true;
        }
        if (d.destinationId() != null && destinationStopIds.contains(d.destinationId())) {
            return true;
        }
        String dest = fold(d.destination());
        if (!dest.isEmpty() && containsAny(dest, destinationContains)) {
            return true;
        }
        if (viaContains.isEmpty()) {
            return false;
        }
        if (!dest.isEmpty() && containsAny(dest, viaContains)) {
            return true;
        }
        for (String stop : d.via()) {
            if (containsAny(fold(stop), viaContains)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsAny(String folded, Set<String> parts) {
        for (String part : parts) {
            if (folded.contains(fold(part))) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesPlatform(Departure d) {
        if (platforms.isEmpty()) {
            return true;
        }
        PlatformKey actual = PlatformKey.of(d);
        for (String p : platforms) {
            if (PlatformKey.parse(p).matches(actual)) {
                return true;
            }
        }
        return false;
    }

    /**
     * One platform-match model for both configured forms. A configured value is parsed into an optional stop area
     * and a platform: "2" → (any area, "2"); a stop point id {@code de:08125:1438:3:2} → (area
     * {@code DE:08125:1438:3}, platform "2"), i.e. the id's last segment is the platform. A departure is reduced to
     * the same shape: the platform that decides (planned if known, else current, else the last segment of its stop
     * point id) and the area of its stop point id. Area and platform are compared with {@link #compact}; an area
     * that either side does not know is not compared. A stop point id therefore follows the planned platform exactly
     * like the short form, and the two forms cannot diverge.
     */
    record PlatformKey(String area, String platform) {

        /** Fewest segments of a stop point (quay) id: {@code de:08125:1438:3:2} (country, district, stop, area, quay). */
        static final int QUAY_SEGMENTS = 5;

        /**
         * Short form → (any area, shortened platform: "Gleis 2" → "2"). Stop point id with at least 5 segments →
         * (area = all but the last segment, platform = last segment). A stop id ({@code de:08125:1438}) or stop area
         * id ({@code de:08125:1438:3}) → (that prefix, {@code null} = any platform below it): a stop id typed into the
         * platform field must not silently empty the board.
         */
        static PlatformKey parse(String configured) {
            String c = compact(configured);
            int cut = c.lastIndexOf(':');
            if (cut <= 0 || cut == c.length() - 1) {
                return new PlatformKey(null, compact(Platforms.shortName(configured)));
            }
            if (c.split(":", -1).length < QUAY_SEGMENTS) {
                return new PlatformKey(c, null);
            }
            return new PlatformKey(c.substring(0, cut), c.substring(cut + 1));
        }

        static PlatformKey of(Departure d) {
            String sp = compact(d.stopPointId());
            int cut = sp.lastIndexOf(':');
            String area = cut > 0 ? sp.substring(0, cut) : null;
            String deciding = d.plannedPlatform() != null ? d.plannedPlatform() : d.platform();
            if (deciding != null) {
                return new PlatformKey(area, compact(Platforms.shortName(deciding)));
            }
            return new PlatformKey(area, cut > 0 && cut < sp.length() - 1 ? sp.substring(cut + 1) : "");
        }

        boolean matches(PlatformKey actual) {
            if (platform == null) {
                // stop or stop area: any platform below it; a departure without stop point id is on this stop's board
                return actual.area() == null || (actual.area() + ":").startsWith(area + ":");
            }
            if (platform.isEmpty() || !platform.equals(actual.platform())) {
                return false;
            }
            return area == null || actual.area() == null || area.equals(actual.area());
        }
    }

    private static Set<String> clean(Set<String> in) {
        if (in == null || in.isEmpty()) {
            return Set.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String s : in) {
            if (s != null && !s.isBlank()) {
                out.add(s.strip());
            }
        }
        return Set.copyOf(out);
    }

    /** Upper case without whitespace; empty string for {@code null}. */
    static String compact(String s) {
        return s == null ? "" : s.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    /** Lower case, German umlauts and ß spelled out, other accents removed; empty string for {@code null}. */
    public static String fold(String s) {
        if (s == null) {
            return "";
        }
        String t = s.toLowerCase(Locale.ROOT)
                .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss");
        t = Normalizer.normalize(t, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return t.replaceAll("\\s+", " ").strip();
    }
}
