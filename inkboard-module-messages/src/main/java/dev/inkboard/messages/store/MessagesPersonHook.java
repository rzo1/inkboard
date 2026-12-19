package dev.inkboard.messages.store;

import dev.inkboard.messages.MessagesModule;
import dev.inkboard.spi.person.PersonDeletionHook;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.person.PersonUsage;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * When a person is deleted, it is removed from the addressees of every message; the messages stay
 * (whatever the admin chose for other modules' items: a message is the admin's text, not the person's
 * data). The usage report lists how many messages address the person. The foreign key
 * {@code messages_addressee.person_id ... ON DELETE CASCADE} is the safety net for an addressee that a
 * concurrent request adds while the person is deleted.
 */
@ApplicationScoped
public class MessagesPersonHook implements PersonDeletionHook {

    private static final Logger LOG = LogManager.getLogger(MessagesPersonHook.class);

    @Inject
    private MessageService messages;

    @Override
    public String moduleId() {
        return MessagesModule.ID;
    }

    @Override
    public List<PersonUsage> usage(long personId) {
        int count = messages.countByAddressee(personId);
        if (count == 0) {
            return List.of();
        }
        return List.of(new PersonUsage(MessagesModule.ID, MessagesModule.text("usage.what"), count,
                MessagesModule.text("usage.whenDeleted")));
    }

    @Override
    @Transactional(Transactional.TxType.MANDATORY)
    public void onPersonDeleted(long personId, PersonDeletionPolicy policy) {
        int removed = messages.removeAddressee(personId);
        if (removed > 0) {
            LOG.info("Deleted person {} removed from the addressees of {} message(s)", personId, removed);
        }
    }
}
