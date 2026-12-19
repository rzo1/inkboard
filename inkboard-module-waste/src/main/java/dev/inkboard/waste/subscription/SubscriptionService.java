package dev.inkboard.waste.subscription;

import dev.inkboard.spi.security.SecretCipher;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.waste.WasteModule;
import dev.inkboard.waste.http.FeedUrls;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The subscription configuration (JPA, unit {@value WasteModule#PERSISTENCE_UNIT}). URL and password are stored
 * encrypted with the core's {@link SecretCipher}. Every method runs in a container transaction.
 */
@ApplicationScoped
@Transactional
public class SubscriptionService {

    /** Upper bound of subscriptions per installation (a household has one or two). */
    public static final int MAX_SUBSCRIPTIONS = 20;

    /**
     * Result of an update.
     *
     * @param fetchChanged URL or credentials changed: the cached pickups belong to the old source
     */
    public record Updated(Subscription subscription, boolean fetchChanged) {
    }

    @PersistenceContext(unitName = WasteModule.PERSISTENCE_UNIT)
    private EntityManager em;

    @Inject
    private SecretCipher cipher;

    @Inject
    private Clock clock;

    /** All subscriptions by name. */
    public List<Subscription> subscriptions() {
        return em.createQuery("SELECT s FROM SubscriptionEntity s ORDER BY s.name, s.id", SubscriptionEntity.class)
                .getResultList().stream().map(this::toSubscription).toList();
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
        SubscriptionEntity entity = new SubscriptionEntity(clock.millis());
        apply(entity, input);
        em.persist(entity);
        em.flush();
        return toSubscription(entity);
    }

    public Updated update(long id, SubscriptionInput input) {
        SubscriptionEntity entity = entity(id);
        Subscription before = toSubscription(entity);
        if (input.passwordChange() == SubscriptionInput.PasswordChange.KEEP && before.password() != null
                && !FeedUrls.sameOrigin(before.url(), input.url())) {
            // never send a stored secret to another server without the admin typing it again
            throw ApiError.invalid("password: enter the password again (the server of the URL changed)");
        }
        apply(entity, input);
        Subscription after = toSubscription(entity);
        boolean fetchChanged = !before.url().equals(after.url())
                || !Objects.equals(before.username(), after.username())
                || !Objects.equals(before.password(), after.password());
        if (fetchChanged) {
            entity.setFetchRevision(entity.getFetchRevision() + 1);
        }
        entity.setUpdatedMs(clock.millis());
        em.flush();
        return new Updated(toSubscription(entity), fetchChanged);
    }

    public void delete(long id) {
        em.remove(entity(id));
        em.flush();
    }

    private void apply(SubscriptionEntity entity, SubscriptionInput input) {
        entity.setName(input.name());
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
        entity.setEnabled(input.enabled());
        entity.setRefreshHours(input.refreshHours());
    }

    private SubscriptionEntity entity(long id) {
        SubscriptionEntity entity = id > 0 ? em.find(SubscriptionEntity.class, id) : null;
        if (entity == null) {
            throw ApiError.notFound("Subscription");
        }
        return entity;
    }

    private Subscription toSubscription(SubscriptionEntity entity) {
        String password = entity.getPasswordEncrypted() == null ? null : cipher.decrypt(entity.getPasswordEncrypted());
        return new Subscription(entity.getId(), entity.getName(), URI.create(cipher.decrypt(entity.getUrlEncrypted())),
                entity.getUsername(), password, entity.isEnabled(), entity.getRefreshHours(),
                entity.getFetchRevision());
    }
}
