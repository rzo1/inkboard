package dev.inkboard.wifi;

import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.ModuleIds;
import dev.inkboard.spi.i18n.Messages;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Locale;

/**
 * The Wi-Fi module: the household's Wi-Fi networks (password AES-GCM encrypted at rest with the core's
 * {@code SecretCipher}, never returned by the API) and the {@code wifi.qr} widget, a QR code guests scan with their
 * phone camera to join the network.
 */
@ApplicationScoped
public class WifiModule implements InkboardModule {

    public static final String ID = "wifi";

    /** Name of the module's JPA persistence unit ({@code META-INF/persistence.xml} of this jar). */
    public static final String PERSISTENCE_UNIT = "inkboard-wifi";

    private static final Messages TEXTS = Messages.load("dev/inkboard/wifi/messages",
            WifiModule.class.getClassLoader());

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String migrationLocation() {
        return ModuleIds.defaultMigrationLocation(ID);
    }

    /** A text of rendered output or of the widget configuration in all languages. */
    public static LocalizedText text(String key) {
        return TEXTS.text(key);
    }

    /** A text in the language of {@code locale} (German if not supported). */
    public static String text(Locale locale, String key, Object... args) {
        return TEXTS.get(locale, key, args);
    }
}
