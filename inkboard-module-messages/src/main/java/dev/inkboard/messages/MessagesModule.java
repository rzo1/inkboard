package dev.inkboard.messages;

import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.ModuleIds;
import dev.inkboard.spi.i18n.Messages;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * The messages module: owner-written rich-text messages (welcome text, message of the day,
 * greetings) with a schedule, edited in the web app and shown by the {@code messages.message}
 * widget.
 */
@ApplicationScoped
public class MessagesModule implements InkboardModule {

    public static final String ID = "messages";

    /** Name of the module's JPA persistence unit ({@code META-INF/persistence.xml} of this jar). */
    public static final String PERSISTENCE_UNIT = "inkboard-messages";

    private static final Messages TEXTS = Messages.load("dev/inkboard/messages/messages",
            MessagesModule.class.getClassLoader());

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
