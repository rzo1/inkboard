package dev.inkboard.transit.provider;

import dev.inkboard.transit.model.ProductClass;
import dev.inkboard.transit.provider.efa.EfaProducts;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static dev.inkboard.transit.TestSupport.BERLIN;
import static org.assertj.core.api.Assertions.assertThat;

class ProviderTextTest {

    @Test
    void stripHtml() {
        assertThat(ProviderText.stripHtml("<div>Zug&nbsp;f&auml;llt <b>aus</b><br/>Ersatz &amp; Bus</div>"))
                .isEqualTo("Zug fällt aus Ersatz & Bus");
        assertThat(ProviderText.stripHtml("Gleis&#160;2 &#x2013; &amp;lt;b&amp;gt; &#38;amp;"))
                .as("numeric entities; double-escaped text stays text").isEqualTo("Gleis 2 – &lt;b&gt; &amp;");
        assertThat(ProviderText.stripHtml("<p></p>")).isNull();
        assertThat(ProviderText.stripHtml(null)).isNull();
    }

    @Test
    void shortPlatform() {
        assertThat(ProviderText.shortPlatform("Gleis 2")).isEqualTo("2");
        assertThat(ProviderText.shortPlatform("Bstg. A")).isEqualTo("A");
        assertThat(ProviderText.shortPlatform("Bussteig 3")).isEqualTo("3");
        assertThat(ProviderText.shortPlatform(" Hp2 ")).isEqualTo("Hp2");
        assertThat(ProviderText.shortPlatform("Gleis")).isEqualTo("Gleis");
        assertThat(ProviderText.shortPlatform(" ")).isNull();
    }

    @Test
    void parseTime() {
        assertThat(ProviderText.parseTime("2026-12-06T12:51:00Z", BERLIN)).isEqualTo(Instant.parse("2026-12-06T12:51:00Z"));
        assertThat(ProviderText.parseTime("2026-12-06T13:51:00+01:00", BERLIN))
                .isEqualTo(Instant.parse("2026-12-06T12:51:00Z"));
        assertThat(ProviderText.parseTime("2026-07-06T13:51:00", BERLIN))
                .as("local time in the fallback zone (summer)").isEqualTo(Instant.parse("2026-07-06T11:51:00Z"));
        assertThat(ProviderText.parseTime("yesterday", BERLIN)).isNull();
        assertThat(ProviderText.parseTime(null, BERLIN)).isNull();
    }

    @Test
    void efaProductClasses() {
        assertThat(EfaProducts.map(13, "R-Bahn", "MEX12")).isEqualTo(ProductClass.REGIONAL_TRAIN);
        assertThat(EfaProducts.map(0, "R-Bahn", "MEX12")).isEqualTo(ProductClass.REGIONAL_TRAIN);
        assertThat(EfaProducts.map(0, "ICE", "ICE 513")).isEqualTo(ProductClass.LONG_DISTANCE_TRAIN);
        assertThat(EfaProducts.map(0, "Zug", "IC 2061")).isEqualTo(ProductClass.LONG_DISTANCE_TRAIN);
        assertThat(EfaProducts.map(0, "Zug", "S4")).isEqualTo(ProductClass.S_BAHN);
        assertThat(EfaProducts.map(1, "S-Bahn", "S4")).isEqualTo(ProductClass.S_BAHN);
        assertThat(EfaProducts.map(2, null, "U14")).isEqualTo(ProductClass.U_BAHN);
        assertThat(EfaProducts.map(3, "Stadtbahn", "S42")).isEqualTo(ProductClass.TRAM);
        assertThat(EfaProducts.map(4, "Straßenbahn", "1")).isEqualTo(ProductClass.TRAM);
        assertThat(EfaProducts.map(5, "Bus", "664")).isEqualTo(ProductClass.BUS);
        assertThat(EfaProducts.map(17, "SEV", "SEV")).isEqualTo(ProductClass.BUS);
        assertThat(EfaProducts.map(9, null, null)).isEqualTo(ProductClass.FERRY);
        assertThat(EfaProducts.map(16, null, null)).isEqualTo(ProductClass.LONG_DISTANCE_TRAIN);
        assertThat(EfaProducts.map(99, null, null)).isEqualTo(ProductClass.OTHER);
        assertThat(EfaProducts.map(null, "Bus", null)).isEqualTo(ProductClass.BUS);
        assertThat(EfaProducts.map(null, "R-Bahn", "MEX18")).isEqualTo(ProductClass.REGIONAL_TRAIN);
        assertThat(EfaProducts.map(null, null, null)).isEqualTo(ProductClass.OTHER);
        assertThat(EfaProducts.mapClass(100)).isNull();
        assertThat(ProductClass.S_BAHN.isTrain()).isTrue();
        assertThat(ProductClass.BUS.isTrain()).isFalse();
    }
}
