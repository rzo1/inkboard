package dev.inkboard.calendar.subscription;

import dev.inkboard.calendar.CalendarModule;
import dev.inkboard.spi.db.SqlStates;
import dev.inkboard.spi.person.PersonDirectory;
import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.spi.security.SecretCipher;
import dev.inkboard.spi.web.ApiError;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.PersistenceException;
import jakarta.transaction.Transactional;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.Optional;

/**
 * The subscription configuration (JPA, unit {@value CalendarModule#PERSISTENCE_UNIT}). URL and password
 * are stored encrypted with the core's {@link SecretCipher}. Every method runs in a container
 * transaction.
 */
@ApplicationScoped
@Transactional
public class SubscriptionService {

    /** Upper bound of subscriptions per installation. */
    public static final int MAX_SUBSCRIPTIONS = 50;

    /**
     * Result of an update.
     *
     * @param fetchChanged kind, URL or credentials changed: the cached data belongs to the old source
     */
    public record Updated(Subscription subscription, boolean fetchChanged) {
    }

    @PersistenceContext(unitName = CalendarModule.PERSISTENCE_UNIT)
    private EntityManager em;

    @Inject
    private SecretCipher cipher;

    @Inject
    private PersonDirectory persons;

    @Inject
    private Clock clock;

    /** All subscriptions by name. */
    public List<Subscription> subscriptions() {
        return entities().stream().map(this::toSubscription).toList();
    }

    public Optional<Subscription> find(long id) {
        SubscriptionEntity entity = id > 0 ? em.find(SubscriptionEntity.class, id) : null;
        return entity == null ? Optional.empty() : Optional.of(toSubscription(entity));
    }

    /** @throws ApiError 404 */
    public Subscription subscription(long id) {
        return find(id).orElseThrow(() -> ApiError.notFound("Subscription"));
    }

    public Subscription create(SubscriptionInput input) {
        long count = em.createQuery("SELECT COUNT(s) FROM SubscriptionEntity s", Long.class).getSingleResult();
        if (count >= MAX_SUBSCRIPTIONS) {
            throw ApiError.conflict("limit_reached", "At most " + MAX_SUBSCRIPTIONS + " subscriptions are supported");
        }
        requireOwner(input.owner());
        SubscriptionEntity entity = new SubscriptionEntity(clock.millis());
        apply(entity, input);
        em.persist(entity);
        flush();
        return toSubscription(entity);
    }

    public Updated update(long id, SubscriptionInput input) {
        SubscriptionEntity entity = entity(id);
        Subscription before = toSubscription(entity);
        requireOwner(input.owner());
        if (input.passwordChange() == SubscriptionInput.PasswordChange.KEEP && before.password() != null
                && !Subscription.sameOrigin(before.url(), input.url())) {
            // never send a stored secret to another server without the admin typing it again
            throw ApiError.invalid("password: enter the password again (the server of the URL changed)");
        }
        apply(entity, input);
        Subscription after = toSubscription(entity);
        boolean fetchChanged = before.kind() != after.kind() || !before.url().equals(after.url())
                || !java.util.Objects.equals(before.username(), after.username())
                || !java.util.Objects.equals(before.password(), after.password());
        if (fetchChanged) {
            entity.setFetchRevision(entity.getFetchRevision() + 1);
        }
        entity.setUpdatedMs(clock.millis());
        flush();
        return new Updated(toSubscription(entity), fetchChanged);
    }

    public void delete(long id) {
        em.remove(entity(id));
        em.flush();
    }

    /**
     * Writes now, not at commit, so a refused owner is answered here: the only foreign key of the table is
     * the owner person. If the person is deleted concurrently, PostgreSQL's key check waits for that
     * transaction and then fails with SQL state 23503: 400 {@code unknown_person} (the transaction is
     * rolled back; in PostgreSQL it cannot continue after a failed statement anyway).
     */
    private void flush() {
        try {
            em.flush();
        } catch (PersistenceException e) {
            if (SqlStates.is(e, SqlStates.FOREIGN_KEY_VIOLATION)) {
                throw ApiError.unknownPerson("ownerPersonId");
            }
            throw e;
        }
    }

    private void requireOwner(PersonRef owner) {
        if (!persons.exists(owner)) {
            throw ApiError.invalid("ownerPersonId: no such person");
        }
    }

    private void apply(SubscriptionEntity entity, SubscriptionInput input) {
        entity.setName(input.name());
        entity.setKind(input.kind().wireName());
        entity.setUrlEncrypted(cipher.encrypt(input.url().toString()));
        entity.setUsername(input.username());
        switch (input.passwordChange()) {
            case SET -> entity.setPasswordEncrypted(cipher.encrypt(input.password()));
            case CLEAR -> entity.setPasswordEncrypted(null);
            case KEEP -> {
                // unchanged
            }
            default -> throw new IllegalStateException("Unknown password change " + input.passwordChange());
        }
        entity.setOwnerPersonId(input.owner().id());
        entity.setColor(input.color());
        entity.setGrayTone(input.grayTone());
        entity.setEnabled(input.enabled());
        entity.setRefreshMinutes(input.refreshMinutes());
    }

    private SubscriptionEntity entity(long id) {
        SubscriptionEntity entity = id > 0 ? em.find(SubscriptionEntity.class, id) : null;
        if (entity == null) {
            throw ApiError.notFound("Subscription");
        }
        return entity;
    }

    private List<SubscriptionEntity> entities() {
        return em.createQuery("SELECT s FROM SubscriptionEntity s ORDER BY s.name, s.id", SubscriptionEntity.class)
                .getResultList();
    }

    private Subscription toSubscription(SubscriptionEntity entity) {
        SubscriptionKind kind = SubscriptionKind.parse(entity.getKind()).orElse(SubscriptionKind.ICS);
        String password = entity.getPasswordEncrypted() == null ? null : cipher.decrypt(entity.getPasswordEncrypted());
        return new Subscription(entity.getId(), entity.getName(), kind, URI.create(cipher.decrypt(entity.getUrlEncrypted())),
                entity.getUsername(), password, PersonRef.ofNullable(entity.getOwnerPersonId()), entity.getColor(),
                entity.getGrayTone(), entity.isEnabled(), entity.getRefreshMinutes(), entity.getFetchRevision());
    }
}
