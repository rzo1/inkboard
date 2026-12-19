package dev.inkboard.weather.warnings;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class LocationKeyTest {

    @Test
    void roundsToThreeDecimalsSoNeighboursShareAFetch() {
        LocationKey a = LocationKey.of(49.07012, 9.15049).orElseThrow();
        LocationKey b = LocationKey.of(49.0699, 9.1501).orElseThrow();
        assertThat(a).isEqualTo(b);
        assertThat(a.id()).isEqualTo("49.070_9.150");
        assertThat(a.display()).isEqualTo("49.070, 9.150");
        assertThat(LocationKey.parse("49.070_9.150")).contains(a);
        assertThat(LocationKey.of(-0.0001, -0.0001).orElseThrow().id()).isEqualTo("0.000_0.000");
        assertThat(LocationKey.of(-33.8688, -151.2093).orElseThrow().id()).isEqualTo("-33.869_-151.209");
    }

    @Test
    void noKeyWithoutACompleteValidLocation() {
        assertThat(LocationKey.of(null, 9.15)).isEmpty();
        assertThat(LocationKey.of(49.07, null)).isEmpty();
        assertThat(LocationKey.of(91.0, 9.0)).isEmpty();
        assertThat(LocationKey.of(Double.NaN, 9.0)).isEmpty();
        assertThat(LocationKey.parse("../etc")).isEmpty();
        assertThat(LocationKey.parse(null)).isEmpty();
    }

    @Test
    void theWfsQueryAsksForThePointInLatitudeLongitudeOrder() {
        URI uri = WfsQuery.uri(WfsQuery.DEFAULT_BASE, new LocationKey(49.07, 9.15));
        assertThat(uri.getScheme()).isEqualTo("https");
        assertThat(uri.getHost()).isEqualTo("maps.dwd.de");
        assertThat(uri.getPath()).isEqualTo("/geoserver/dwd/ows");
        String query = URLDecoder.decode(uri.getRawQuery(), StandardCharsets.UTF_8);
        assertThat(query).contains("service=WFS", "version=2.0.0", "request=GetFeature",
                "typeNames=dwd:Warnungen_Gemeinden", "outputFormat=application/json",
                "CQL_FILTER=INTERSECTS(THE_GEOM,POINT(49.070 9.150))", "count=100")
                .doesNotContain("THE_GEOM,AREADESC").contains("propertyName=AREADESC,");
        assertThat(uri.getRawQuery()).doesNotContain(" ", "+");
        assertThat(WfsQuery.uri("http://127.0.0.1:8080/ows?x=1", new LocationKey(1, 2)).toString())
                .startsWith("http://127.0.0.1:8080/ows?x=1&service=WFS");
    }
}
