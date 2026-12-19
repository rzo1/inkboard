package dev.inkboard.photo;

import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.ModuleIds;
import dev.inkboard.spi.i18n.Messages;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * The photo module: color photos uploaded from the phone or desktop, normalized and stored on the server, converted
 * to the target's gray levels when rendered, and shown by the {@code photo.daily} widget ("Foto des Tages").
 */
@ApplicationScoped
public class PhotoModule implements InkboardModule {

    public static final String ID = "photo";

    /** Name of the module's JPA persistence unit ({@code META-INF/persistence.xml} of this jar). */
    public static final String PERSISTENCE_UNIT = "inkboard-photo";

    private static final Messages TEXTS = Messages.load("dev/inkboard/photo/messages", PhotoModule.class.getClassLoader());

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String migrationLocation() {
        return ModuleIds.defaultMigrationLocation(ID);
    }

    /** Texts of rendered output and of the widget configuration. */
    public static Messages texts() {
        return TEXTS;
    }

    public static LocalizedText text(String key) {
        return TEXTS.text(key);
    }
}
