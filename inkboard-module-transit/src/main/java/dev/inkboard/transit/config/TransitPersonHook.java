package dev.inkboard.transit.config;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.person.PersonDeletionHook;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.person.PersonUsage;
import dev.inkboard.transit.TransitModule;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * When a person is deleted: with {@code items=shared} the person is removed from every commute (a commute nobody
 * else travels on becomes shared); with {@code items=delete} the commutes only this person travels on are deleted
 * and the person is removed from the others. Runs in the core's deleting transaction.
 */
@ApplicationScoped
public class TransitPersonHook implements PersonDeletionHook {

    private static final Logger LOG = LogManager.getLogger(TransitPersonHook.class);

    @Inject
    private CommuteService commutes;

    @Override
    public String moduleId() {
        return TransitModule.ID;
    }

    @Override
    public List<PersonUsage> usage(long personId) {
        int count = commutes.usage(personId);
        if (count == 0) {
            return List.of();
        }
        return List.of(new PersonUsage(TransitModule.ID, LocalizedText.of("Pendelstrecken", "commutes"), count,
                LocalizedText.of("werden gemeinsam oder mit „Einträge löschen“ gelöscht, wenn niemand sonst sie nutzt",
                        "become shared, or are deleted with \"delete items\" if nobody else uses them")));
    }

    @Override
    @Transactional(Transactional.TxType.MANDATORY)
    public void onPersonDeleted(long personId, PersonDeletionPolicy policy) {
        int deleted = commutes.releasePerson(personId, policy);
        LOG.info("Person {} removed from the commutes ({}), {} commute(s) deleted", personId, policy.wireName(),
                deleted);
    }
}
