package dev.inkboard.weather.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.net.BlockedUrlException;
import dev.inkboard.spi.net.HostResolver;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import java.net.InetAddress;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The weather fetches (public DWD servers) never reach the LAN, whatever the installation policy allows. */
class WeatherHttpPolicyTest {

    private static final HostResolver DNS = host -> List.of(InetAddress.ofLiteral(
            host.equals("dwd-mirror.lan") ? "192.168.1.20" : "141.38.2.26"));

    @Test
    void theInstallationGuardIsNarrowedToPublicAddresses() {
        UrlGuard weather = WeatherHttp.publicOnly(new UrlGuard(UrlGuardPolicy.DEFAULT, DNS));
        assertThat(weather.policy()).isEqualTo(UrlGuardPolicy.PUBLIC_ONLY);
        assertThatThrownBy(() -> weather.check(URI.create("http://dwd-mirror.lan/x.kmz")))
                .isInstanceOf(BlockedUrlException.class);
    }

    @Test
    void theLoopbackSwitchOfTheTestsIsKept() throws Exception {
        UrlGuard weather = WeatherHttp.publicOnly(new UrlGuard(UrlGuardPolicy.DEFAULT.withLoopback(true), DNS));
        assertThat(weather.policy()).isEqualTo(UrlGuardPolicy.PUBLIC_ONLY.withLoopback(true));
        assertThat(weather.check(URI.create("https://opendata.dwd.de/x.kmz")).allPublic()).isTrue();
    }
}
