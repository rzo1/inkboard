package dev.inkboard.wifi.store;

import java.util.List;

/**
 * What the {@code wifi.qr} widget reads: the networks for the editor's choice and the credentials of one network
 * for a render. Implemented by {@link WifiNetworkService} (database) and by in-memory sources (tests, gallery).
 */
public interface WifiNetworks {

    /** All networks by name, without passwords. */
    List<WifiNetwork> networks();

    /** The decrypted credentials of one network, for one render; never logged. */
    CredentialsLookup credentials(long id);
}
