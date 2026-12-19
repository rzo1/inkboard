package dev.inkboard.wifi.demo;

import dev.inkboard.wifi.qr.WifiCredentials;
import dev.inkboard.wifi.qr.WifiSecurity;
import dev.inkboard.wifi.store.CredentialsLookup;
import dev.inkboard.wifi.store.WifiNetwork;
import dev.inkboard.wifi.store.WifiNetworks;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Fixed demo networks for the screenshot gallery and tests (made-up names and passwords, no real credentials):
 * {@link #GUEST} a WPA guest network, {@link #CAFE} an open network with special characters in its name.
 * Not a CDI bean.
 */
public final class WifiDemoData {

    /** Id of the WPA guest network "Gäste-WLAN". */
    public static final long GUEST = 1;
    /** Id of the open network "Café" (SSID with the characters the payload escapes). */
    public static final long CAFE = 2;

    private WifiDemoData() {
    }

    /** The demo networks. */
    public static WifiNetworks source() {
        Map<Long, Entry> networks = new LinkedHashMap<>();
        networks.put(GUEST, new Entry("Gäste-WLAN", new WifiCredentials("Inkboard-Gast", WifiSecurity.WPA,
                "Sonnenschein-2026", false)));
        networks.put(CAFE, new Entry("Café", new WifiCredentials("Café;Gäste,1:\"x\"\\", WifiSecurity.NOPASS, null,
                false)));
        return of(networks);
    }

    /** A network of an in-memory source. */
    public record Entry(String name, WifiCredentials credentials) {
    }

    /** An in-memory source of the given networks (by id, in this order). */
    public static WifiNetworks of(Map<Long, Entry> networks) {
        Map<Long, Entry> copy = new LinkedHashMap<>(networks);
        return new WifiNetworks() {
            @Override
            public List<WifiNetwork> networks() {
                List<WifiNetwork> list = new ArrayList<>();
                copy.forEach((id, entry) -> list.add(new WifiNetwork(id, entry.name(), entry.credentials().ssid(),
                        entry.credentials().security(), entry.credentials().hidden(),
                        entry.credentials().password() != null, 0, 0, 0)));
                return list;
            }

            @Override
            public CredentialsLookup credentials(long id) {
                Entry entry = copy.get(id);
                return entry == null ? new CredentialsLookup.Missing()
                        : new CredentialsLookup.Found(entry.name(), entry.credentials());
            }
        };
    }
}
