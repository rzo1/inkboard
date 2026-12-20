package dev.inkboard.photo.store;

import dev.inkboard.photo.PhotoModule;
import dev.inkboard.photo.image.PhotoNormalizer;
import dev.inkboard.photo.image.QuarterTurn;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.db.SqlStates;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.PersistenceException;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Photos in the database: metadata through JPA (persistence unit {@value PhotoModule#PERSISTENCE_UNIT}), the image
 * bytes ({@code photo_data}) through the {@link Jdbc} helper in the same JTA transaction. Input is validated by the
 * caller; this service only stores it.
 */
@ApplicationScoped
@Transactional
public class PhotoService implements PhotoLibrary {

    private static final Pattern UUID_PATTERN = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    /** No photo with that id. */
    public static final class NotFoundException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        NotFoundException() {
            super("Photo not found");
        }
    }

    /** The version the client sent is not the current one; {@link #current()} is (if known, else {@code null}). */
    public static final class ConflictException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final transient Photo current;

        public ConflictException(Photo current) {
            super("The photo was changed in the meantime");
            this.current = current;
        }

        public Photo current() {
            return current;
        }
    }

    /** A person of the photo does not exist (any more): the foreign key to {@code core_person} refused it. */
    public static final class UnknownPersonException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        UnknownPersonException(Throwable cause) {
            super("A person does not exist", cause);
        }
    }

    @PersistenceContext(unitName = PhotoModule.PERSISTENCE_UNIT)
    private EntityManager em;

    @Inject
    private Jdbc jdbc;

    @Inject
    private Clock clock;

    /** All photos, newest upload first. */
    public List<Photo> photos() {
        return em.createQuery("SELECT p FROM PhotoEntity p ORDER BY p.createdMs DESC, p.id", PhotoEntity.class)
                .getResultList().stream().map(PhotoService::toPhoto).toList();
    }

    @Override
    public List<Photo> enabledPhotos() {
        return em.createQuery("SELECT p FROM PhotoEntity p WHERE p.enabled = TRUE ORDER BY p.createdMs, p.id",
                PhotoEntity.class).getResultList().stream().map(PhotoService::toPhoto).toList();
    }

    @Override
    public int count() {
        return ((Number) em.createQuery("SELECT COUNT(p) FROM PhotoEntity p").getSingleResult()).intValue();
    }

    @Override
    public Optional<Photo> photo(String id) {
        return entity(id).map(PhotoService::toPhoto);
    }

    @Override
    public Optional<byte[]> master(String id) {
        return valid(id) ? jdbc.queryOne("SELECT master FROM photo_data WHERE photo_id = ?", row -> row.getBytes(1), id)
                : Optional.empty();
    }

    public Optional<byte[]> thumb(String id) {
        return valid(id) ? jdbc.queryOne("SELECT thumb FROM photo_data WHERE photo_id = ?", row -> row.getBytes(1), id)
                : Optional.empty();
    }

    /** Stores a normalized upload with its first metadata (both rows in one transaction). */
    public Photo create(PhotoNormalizer.Normalized image, Photo.Data data) {
        PhotoEntity entity = new PhotoEntity(UUID.randomUUID().toString(), clock.millis());
        apply(entity, data);
        entity.setWidth(image.width());
        entity.setHeight(image.height());
        entity.setMasterBytes(image.master().length);
        em.persist(entity);
        flush();
        jdbc.update("INSERT INTO photo_data (photo_id, master, thumb) VALUES (?, ?, ?)", entity.getId(),
                image.master(), image.thumb());
        return toPhoto(entity);
    }

    /**
     * @throws NotFoundException if there is no such photo
     * @throws ConflictException if {@code version} is not the current one
     */
    public Photo update(String id, int version, Photo.Data data) {
        PhotoEntity entity = entity(id).orElseThrow(NotFoundException::new);
        if (entity.getVersion() != version) {
            throw new ConflictException(toPhoto(entity));
        }
        apply(entity, data);
        entity.setUpdatedMs(Math.max(entity.getUpdatedMs(), clock.millis()));
        flush();
        return toPhoto(entity);
    }

    /**
     * Replaces the image of a photo by its turned form (master, thumbnail, size) and moves the focal point with it,
     * in one transaction with the metadata. The version is checked like in {@link #update} and goes up.
     *
     * @throws NotFoundException if there is no such photo
     * @throws ConflictException if {@code version} is not the current one
     */
    public Photo replaceImage(String id, int version, QuarterTurn.Turned image, double focalX, double focalY) {
        PhotoEntity entity = entity(id).orElseThrow(NotFoundException::new);
        if (entity.getVersion() != version) {
            throw new ConflictException(toPhoto(entity));
        }
        entity.setWidth(image.width());
        entity.setHeight(image.height());
        entity.setMasterBytes(image.master().length);
        entity.setFocalX(focalX);
        entity.setFocalY(focalY);
        entity.setUpdatedMs(Math.max(entity.getUpdatedMs() + 1, clock.millis()));
        flush();
        jdbc.update("UPDATE photo_data SET master = ?, thumb = ? WHERE photo_id = ?", image.master(), image.thumb(),
                id);
        return toPhoto(entity);
    }

    /** Switches a photo on or off without a version check (list toggle). */
    public Photo setEnabled(String id, boolean enabled) {
        PhotoEntity entity = entity(id).orElseThrow(NotFoundException::new);
        if (entity.isEnabled() != enabled) {
            entity.setEnabled(enabled);
            entity.setUpdatedMs(Math.max(entity.getUpdatedMs(), clock.millis()));
            flush();
        }
        return toPhoto(entity);
    }

    /** Deletes the photo; its bytes go with it ({@code photo_data ... ON DELETE CASCADE}). */
    public void delete(String id) {
        PhotoEntity entity = entity(id).orElseThrow(NotFoundException::new);
        em.remove(entity);
        flush();
    }

    /** Album names in use, sorted. */
    public List<String> albums() {
        return em.createQuery("SELECT DISTINCT p.album FROM PhotoEntity p WHERE p.album <> ''", String.class)
                .getResultList().stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    /** All tags in use, sorted. */
    public List<String> tags() {
        return em.createQuery("SELECT p.tags FROM PhotoEntity p", String.class).getResultList().stream()
                .flatMap(tags -> Tags.split(tags).stream()).distinct().sorted().toList();
    }

    /** How many photos show the person. */
    public int countByPerson(long personId) {
        Number count = (Number) em.createNativeQuery("SELECT COUNT(*) FROM photo_person WHERE person_id = ?1")
                .setParameter(1, personId).getSingleResult();
        return count.intValue();
    }

    /** Removes the person from every photo; the photos stay. Part of the caller's transaction. */
    public int removePerson(long personId) {
        return em.createNativeQuery("DELETE FROM photo_person WHERE person_id = ?1").setParameter(1, personId)
                .executeUpdate();
    }

    private void flush() {
        try {
            em.flush();
        } catch (OptimisticLockException e) {
            throw new ConflictException(null);
        } catch (PersistenceException e) {
            if (SqlStates.is(e, SqlStates.FOREIGN_KEY_VIOLATION)) {
                throw new UnknownPersonException(e);
            }
            throw e;
        }
    }

    private static boolean valid(String id) {
        return id != null && UUID_PATTERN.matcher(id).matches();
    }

    private Optional<PhotoEntity> entity(String id) {
        return valid(id) ? Optional.ofNullable(em.find(PhotoEntity.class, id)) : Optional.empty();
    }

    private static void apply(PhotoEntity entity, Photo.Data data) {
        entity.setCaption(data.caption());
        entity.setTakenOn(data.takenOn());
        entity.setAlbum(data.album());
        entity.setTags(Tags.join(data.tags()));
        entity.setPersons(data.persons());
        entity.setEnabled(data.enabled());
        entity.setFocalX(data.focalX());
        entity.setFocalY(data.focalY());
    }

    static Photo toPhoto(PhotoEntity entity) {
        List<Long> persons = new ArrayList<>(entity.getPersons());
        persons.sort(null);
        return new Photo(entity.getId(), entity.getCaption(), entity.getTakenOn(), entity.getAlbum(),
                Tags.split(entity.getTags()), persons, entity.isEnabled(), entity.getFocalX(), entity.getFocalY(),
                entity.getWidth(), entity.getHeight(), entity.getMasterBytes(), entity.getVersion(),
                Instant.ofEpochMilli(entity.getCreatedMs()), Instant.ofEpochMilli(entity.getUpdatedMs()));
    }
}
