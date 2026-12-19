package dev.inkboard.weather.warnings;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * The request to DWD's GeoServer WFS for the warnings at a point:
 * {@code <base>?service=WFS&version=2.0.0&request=GetFeature&typeNames=dwd:Warnungen_Gemeinden
 * &outputFormat=application/json&propertyName=...&count=100&CQL_FILTER=INTERSECTS(THE_GEOM,POINT(<lat> <lon>))}.
 * WFS 2.0 with EPSG:4326 uses latitude/longitude axis order (checked against maps.dwd.de on 2026-12-19). Only the needed properties are requested, so the municipality polygons are not sent.
 */
public final class WfsQuery {

    /** DWD's official GeoServer (GeoWebService), OWS endpoint of the workspace "dwd". */
    public static final String DEFAULT_BASE = "https://maps.dwd.de/geoserver/dwd/ows";
    public static final String LAYER = "dwd:Warnungen_Gemeinden";
    static final String PROPERTIES = "AREADESC,NAME,WARNCELLID,IDENTIFIER,SENT,STATUS,MSGTYPE,CATEGORY,EVENT,URGENCY,"
            + "SEVERITY,CERTAINTY,EC_II,EC_GROUP,EFFECTIVE,ONSET,EXPIRES,HEADLINE,DESCRIPTION,INSTRUCTION";
    static final int COUNT = 100;

    private WfsQuery() {
    }

    public static URI uri(String base, LocationKey location) {
        String filter = String.format(Locale.ROOT, "INTERSECTS(THE_GEOM,POINT(%.3f %.3f))", location.latitude(),
                location.longitude());
        String query = "service=WFS&version=2.0.0&request=GetFeature"
                + "&typeNames=" + encode(LAYER)
                + "&outputFormat=" + encode("application/json")
                + "&propertyName=" + encode(PROPERTIES)
                + "&count=" + COUNT
                + "&CQL_FILTER=" + encode(filter);
        return URI.create(base + (base.contains("?") ? "&" : "?") + query);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
