package dev.inkboard.messages.store;

import dev.inkboard.messages.MessagesModule;
import dev.inkboard.messages.doc.DocumentParser;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.schedule.Schedule;
import dev.inkboard.spi.db.SqlStates;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonReader;
import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.PersistenceException;
import jakarta.transaction.Transactional;
import java.io.StringReader;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Messages in the database (JPA, persistence unit {@value MessagesModule#PERSISTENCE_UNIT}). Input is
 * validated by the caller ({@link Message.Data}); this service only stores it.
 */
@ApplicationScoped
@Transactional
public class MessageService {

    private static final Logger LOG = LogManager.getLogger(MessageService.class);
    private static final Pattern UUID_PATTERN = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    /** No message with that id. */
    public static final class NotFoundException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        NotFoundException() {
            super("Message not found");
        }
    }

    /** The version the client sent is not the current one; {@link #current()} is (if known, else {@code null}). */
    public static final class ConflictException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final transient Message current;

        public ConflictException(Message current) {
            super("The message was changed in the meantime");
            this.current = current;
        }

        public Message current() {
            return current;
        }
    }

    /**
     * An addressee person does not exist (any more): the foreign key to {@code core_person} refused the
     * row, for example because the person was deleted while the message was saved.
     */
    public static final class UnknownPersonException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        UnknownPersonException(Throwable cause) {
            super("An addressee person does not exist", cause);
        }
    }

    @PersistenceContext(unitName = MessagesModule.PERSISTENCE_UNIT)
    private EntityManager em;

    @Inject
    private Clock clock;

    /** All messages, by title. */
    public List<Message> messages() {
        return em.createQuery("SELECT m FROM MessageEntity m ORDER BY m.title, m.createdMs, m.id", MessageEntity.class)
                .getResultList().stream().map(MessageService::toMessage).toList();
    }

    /** The enabled messages, oldest first (the order of rotation). */
    public List<Message> enabledMessages() {
        return em.createQuery("SELECT m FROM MessageEntity m WHERE m.enabled = TRUE ORDER BY m.createdMs, m.id",
                MessageEntity.class).getResultList().stream().map(MessageService::toMessage).toList();
    }

    public Optional<Message> find(String id) {
        return entity(id).map(MessageService::toMessage);
    }

    public Message create(Message.Data data) {
        MessageEntity entity = new MessageEntity(UUID.randomUUID().toString(), clock.millis());
        apply(entity, data);
        em.persist(entity);
        flush(entity);
        return toMessage(entity);
    }

    /**
     * @throws NotFoundException if there is no such message
     * @throws ConflictException if {@code version} is not the current one
     */
    public Message update(String id, int version, Message.Data data) {
        MessageEntity entity = entity(id).orElseThrow(NotFoundException::new);
        if (entity.getVersion() != version) {
            throw new ConflictException(toMessage(entity));
        }
        apply(entity, data);
        entity.setUpdatedMs(Math.max(entity.getUpdatedMs(), clock.millis()));
        flush(entity);
        return toMessage(entity);
    }

    /** Switches a message on or off without a version check (list toggle). */
    public Message setEnabled(String id, boolean enabled) {
        MessageEntity entity = entity(id).orElseThrow(NotFoundException::new);
        if (entity.isEnabled() != enabled) {
            entity.setEnabled(enabled);
            entity.setUpdatedMs(Math.max(entity.getUpdatedMs(), clock.millis()));
            flush(entity);
        }
        return toMessage(entity);
    }

    /**
     * @throws NotFoundException if there is no such message
     * @throws ConflictException if it was changed concurrently (version check of the delete, flushed here so
     *                           it does not first show as a rollback at commit)
     */
    public void delete(String id) {
        MessageEntity entity = entity(id).orElseThrow(NotFoundException::new);
        em.remove(entity);
        flush(entity);
    }

    /** How many messages address the person (for the persons' deletion dialog). */
    public int countByAddressee(long personId) {
        Number count = (Number) em.createNativeQuery("SELECT COUNT(*) FROM messages_addressee WHERE person_id = ?1")
                .setParameter(1, personId).getSingleResult();
        return count.intValue();
    }

    /**
     * Removes the person from every message's addressees; the messages stay (a message without
     * addressees is for everybody). Part of the caller's transaction (person deletion).
     *
     * @return how many messages addressed the person
     */
    public int removeAddressee(long personId) {
        return em.createNativeQuery("DELETE FROM messages_addressee WHERE person_id = ?1")
                .setParameter(1, personId).executeUpdate();
    }

    /** All tags in use, sorted. */
    public List<String> tags() {
        return em.createQuery("SELECT m.tags FROM MessageEntity m", String.class).getResultList().stream()
                .flatMap(tags -> Tags.split(tags).stream()).distinct().sorted().toList();
    }

    private void flush(MessageEntity entity) {
        try {
            em.flush();
        } catch (OptimisticLockException e) {
            // a concurrent change committed first; the transaction is rolled back, the caller reads the current state
            throw new ConflictException(null);
        } catch (PersistenceException e) {
            if (parentMissing(e)) {
                throw new UnknownPersonException(e);
            }
            throw e;
        }
    }

    /** Whether a foreign key refused the write because the referenced row (here: a person) is missing. */
    public static boolean parentMissing(Throwable e) {
        // PostgreSQL 23503; a person deleted concurrently is found by the FK check (it locks the parent row)
        return SqlStates.is(e, SqlStates.FOREIGN_KEY_VIOLATION);
    }

    private Optional<MessageEntity> entity(String id) {
        return id != null && UUID_PATTERN.matcher(id).matches() ? Optional.ofNullable(em.find(MessageEntity.class, id))
                : Optional.empty();
    }

    private static void apply(MessageEntity entity, Message.Data data) {
        entity.setTitle(data.title());
        entity.setContent(data.content().toJson().toString());
        entity.setEnabled(data.enabled());
        entity.setTags(Tags.join(data.tags()));
        entity.setAddressees(data.addressees());
        Schedule schedule = data.schedule();
        entity.setDateFrom(schedule.from());
        entity.setDateUntil(schedule.until());
        entity.setDays(Schedule.formatDays(schedule.days()));
        entity.setStartMinute(schedule.startMinute());
        entity.setEndMinute(schedule.endMinute());
    }

    static Message toMessage(MessageEntity entity) {
        return new Message(entity.getId(), entity.getTitle(), content(entity), entity.isEnabled(),
                Tags.split(entity.getTags()), new ArrayList<>(entity.getAddressees()),
                new Schedule(entity.getDateFrom(), entity.getDateUntil(), Schedule.parseDays(entity.getDays()),
                        entity.getStartMinute(), entity.getEndMinute()),
                entity.getVersion(), Instant.ofEpochMilli(entity.getCreatedMs()),
                Instant.ofEpochMilli(entity.getUpdatedMs()));
    }

    /** The stored document; a document that no longer passes the rules is shown as empty (and logged). */
    private static RichDocument content(MessageEntity entity) {
        try (JsonReader reader = Json.createReader(new StringReader(entity.getContent()))) {
            return DocumentParser.parse(reader.readValue(), "content");
        } catch (RuntimeException e) {
            LOG.warn("Stored content of message {} is not valid any more: {}", entity.getId(), e.getMessage());
            return RichDocument.EMPTY;
        }
    }
}
