package dev.inkboard.photo.store;

import dev.inkboard.photo.PhotoModule;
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
 * When a person is deleted, it is removed from every photo; the photos stay (a family photo is not the person's own
 * data). The foreign key {@code photo_person.person_id ... ON DELETE CASCADE} is the safety net for an assignment a
 * concurrent request adds while the person is deleted.
 */
@ApplicationScoped
public class PhotoPersonHook implements PersonDeletionHook {

    private static final Logger LOG = LogManager.getLogger(PhotoPersonHook.class);

    @Inject
    private PhotoService photos;

    @Override
    public String moduleId() {
        return PhotoModule.ID;
    }

    @Override
    public List<PersonUsage> usage(long personId) {
        int count = photos.countByPerson(personId);
        if (count == 0) {
            return List.of();
        }
        return List.of(new PersonUsage(PhotoModule.ID, PhotoModule.text("usage.what"), count,
                PhotoModule.text("usage.whenDeleted")));
    }

    @Override
    @Transactional(Transactional.TxType.MANDATORY)
    public void onPersonDeleted(long personId, PersonDeletionPolicy policy) {
        int removed = photos.removePerson(personId);
        if (removed > 0) {
            LOG.info("Deleted person {} removed from {} photo(s)", personId, removed);
        }
    }
}
