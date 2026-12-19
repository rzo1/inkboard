package dev.inkboard.transit.config;

import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.db.SqlStates;
import dev.inkboard.spi.security.SecretCipher;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.transit.TransitModule;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.Optional;

/**
 * The provider configuration (JPA, unit {@value TransitModule#PERSISTENCE_UNIT}). API key and client id are
 * stored encrypted with the core's {@link SecretCipher}. Every method runs in a container transaction, and none of
 * them talks to a provider (no transaction spans an HTTP call).
 *
 * <p>PostgreSQL (M6c): a new provider claims its id with {@code INSERT ... ON CONFLICT (id) DO NOTHING} (two
 * concurrent creates of the same kind get {@code efa} and {@code efa-2}, never a unique violation); a provider in use
 * is protected by the foreign key {@code transit_commute.provider_id} ({@code ON DELETE RESTRICT}): its deletion
 * fails with 23001 ({@code restrict_violation}), answered with 409 {@code in_use}, also when the commute is saved
 * concurrently.
 */
@ApplicationScoped
@Transactional
public class ProviderService {

    public static final int MAX_PROVIDERS = 10;

    @PersistenceContext(unitName = TransitModule.PERSISTENCE_UNIT)
    private EntityManager em;

    @Inject
    private SecretCipher cipher;

    @Inject
    private Jdbc jdbc;

    @Inject
    private Clock clock;

    /** All providers by name. */
    public List<ProviderConfig> providers() {
        return em.createQuery("SELECT p FROM ProviderEntity p ORDER BY p.name, p.id", ProviderEntity.class)
                .getResultList().stream().map(this::toConfig).toList();
    }

    public Optional<ProviderConfig> find(String id) {
        ProviderEntity entity = id == null || id.isBlank() || id.length() > 32 ? null : em.find(ProviderEntity.class, id);
        return Optional.ofNullable(entity).map(this::toConfig);
    }

    /** @throws ApiError 404 */
    public ProviderConfig provider(String id) {
        return find(id).orElseThrow(() -> ApiError.notFound("Provider"));
    }

    public ProviderConfig create(ProviderInput input) {
        // count under the module's lock row (as CommuteService#create): concurrent creates cannot pass the limit
        jdbc.query("SELECT lock_name FROM transit_lock WHERE lock_name = 'providers' FOR UPDATE", rs -> rs.getString(1));
        long count = em.createQuery("SELECT COUNT(p) FROM ProviderEntity p", Long.class).getSingleResult();
        if (count >= MAX_PROVIDERS) {
            throw ApiError.conflict("limit_reached", "At most " + MAX_PROVIDERS + " providers are supported");
        }
        String id = claimId(input, clock.millis());
        ProviderEntity entity = em.find(ProviderEntity.class, id);
        apply(entity, input);
        em.flush();
        return toConfig(entity);
    }

    public ProviderConfig update(String id, ProviderInput input) {
        ProviderEntity entity = entity(id);
        apply(entity, input);
        entity.setUpdatedMs(clock.millis());
        return toConfig(entity);
    }

    /**
     * Deletes the provider. The foreign key of the commutes decides whether it is in use (no count before the
     * delete, which a concurrently saved commute could slip past): a commute committed first makes the delete fail
     * with 23001 ({@code ON DELETE RESTRICT}; 23503 with {@code NO ACTION}); a commute saved while the delete is not
     * committed waits for it and then fails itself.
     *
     * @throws ApiError 409 {@code in_use} while a commute uses the provider
     */
    public void delete(String id) {
        ProviderEntity entity = entity(id);
        em.remove(entity);
        try {
            em.flush();
        } catch (PersistenceException e) {
            if (SqlStates.find(e, SqlStates.PARENT_IN_USE).isPresent()) {
                throw ApiError.conflict("in_use", "The provider is used by a commute");
            }
            throw e;
        }
    }

    /**
     * Inserts the row under the first free id of the kind ({@code efa}, {@code efa-2}, ...) and returns that id. The
     * insert itself decides ({@code ON CONFLICT DO NOTHING}), so a concurrent create never fails with a unique
     * violation; the other columns are set through JPA afterwards in the same transaction.
     */
    private String claimId(ProviderInput input, long now) {
        String prefix = input.kind().wireName();
        for (int n = 1; n < 1000; n++) {
            String candidate = n == 1 ? prefix : prefix + "-" + n;
            int inserted = jdbc.update("INSERT INTO transit_provider (id, name, kind, base_url, enabled, created_ms,"
                    + " updated_ms) VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING", candidate, input.name(),
                    prefix, input.baseUrl().toString(), input.enabled(), now, now);
            if (inserted == 1) {
                return candidate;
            }
        }
        throw ApiError.conflict("limit_reached", "No free provider id");
    }

    private void apply(ProviderEntity entity, ProviderInput input) {
        entity.setName(input.name());
        entity.setBaseUrl(input.baseUrl().toString());
        entity.setApiKeyHeader(input.apiKeyHeader());
        switch (input.apiKey()) {
            case SET -> entity.setApiKeyEncrypted(cipher.encrypt(input.apiKeyValue()));
            case CLEAR -> entity.setApiKeyEncrypted(null);
            case KEEP -> {
                // unchanged
            }
            default -> throw new IllegalStateException("Unknown change " + input.apiKey());
        }
        switch (input.clientId()) {
            case SET -> entity.setClientIdEncrypted(cipher.encrypt(input.clientIdValue()));
            case CLEAR -> entity.setClientIdEncrypted(null);
            case KEEP -> {
                // unchanged
            }
            default -> throw new IllegalStateException("Unknown change " + input.clientId());
        }
        entity.setEnabled(input.enabled());
    }

    private ProviderEntity entity(String id) {
        ProviderEntity entity = id == null || id.isBlank() || id.length() > 32 ? null : em.find(ProviderEntity.class, id);
        if (entity == null) {
            throw ApiError.notFound("Provider");
        }
        return entity;
    }

    private ProviderConfig toConfig(ProviderEntity entity) {
        ProviderKind kind = ProviderKind.parse(entity.getKind()).orElse(ProviderKind.EFA);
        return new ProviderConfig(entity.getId(), entity.getName(), kind, URI.create(entity.getBaseUrl()),
                entity.getApiKeyHeader(), decrypt(entity.getApiKeyEncrypted()), decrypt(entity.getClientIdEncrypted()),
                entity.isEnabled());
    }

    private String decrypt(String encrypted) {
        return encrypted == null ? null : cipher.decrypt(encrypted);
    }
}
