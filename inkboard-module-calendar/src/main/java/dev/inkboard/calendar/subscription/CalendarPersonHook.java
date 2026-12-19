package dev.inkboard.calendar.subscription;

import dev.inkboard.calendar.CalendarModule;
import dev.inkboard.calendar.cache.CalendarStore;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.person.PersonDeletionHook;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.person.PersonUsage;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * When a person is deleted, their calendar subscriptions become shared (household) subscriptions,
 * whatever the policy: a calendar feed is not the person's data, deleting it with the person would
 * surprise, and the calendar keeps working. Runs in the core's deleting transaction.
 */
@ApplicationScoped
public class CalendarPersonHook implements PersonDeletionHook {

    private static final Logger LOG = LogManager.getLogger(CalendarPersonHook.class);

    @Inject
    private CalendarStore store;

    @Inject
    private Clock clock;

    @Override
    public String moduleId() {
        return CalendarModule.ID;
    }

    @Override
    public List<PersonUsage> usage(long personId) {
        int count = store.ownedBy(personId);
        if (count == 0) {
            return List.of();
        }
        return List.of(new PersonUsage(CalendarModule.ID, LocalizedText.of("Kalender-Abos", "calendar subscriptions"),
                count, LocalizedText.of("werden gemeinsam (Haushalt)", "become shared (household)")));
    }

    @Override
    @Transactional(Transactional.TxType.MANDATORY)
    public void onPersonDeleted(long personId, PersonDeletionPolicy policy) {
        int released = store.releaseOwner(personId, clock.instant());
        if (released > 0) {
            LOG.info("{} calendar subscription(s) of person {} are shared now", released, personId);
        }
    }
}
