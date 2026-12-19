package dev.inkboard.wifi.store;

import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.security.SecretCipher;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.wifi.WifiModule;
import dev.inkboard.wifi.qr.WifiCredentials;
import dev.inkboard.wifi.qr.WifiSecurity;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.util.List;
import java.util.Optional;

/**
 * The Wi-Fi networks (JPA, unit {@value WifiModule#PERSISTENCE_UNIT}). The password is encrypted with the core's
 * {@link SecretCipher} before it is stored and decrypted only for a render ({@link #credentials}); it is never part
 * of a {@link WifiNetwork}, an error message or a log line. Every method runs in a container transaction.
 */
@ApplicationScoped
@Transactional
public class WifiNetworkService implements WifiNetworks {

    public static final int MAX_NETWORKS = 20;

    @PersistenceContext(unitName = WifiModule.PERSISTENCE_UNIT)
    private EntityManager em;

    @Inject
    private SecretCipher cipher;

    @Inject
    private Jdbc jdbc;

    @Inject
    private Clock clock;

    /** A network was changed since the client loaded its version; {@link #current()} is the stored one. */
    public static final class ConflictException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final transient WifiNetwork current;

        ConflictException(WifiNetwork current) {
            super("The network was changed in the meantime", null, false, false);
            this.current = current;
        }

        public WifiNetwork current() {
            return current;
        }
    }

    @Override
    public List<WifiNetwork> networks() {
        return em.createQuery("SELECT n FROM WifiNetworkEntity n ORDER BY n.name, n.id", WifiNetworkEntity.class)
                .getResultList().stream().map(WifiNetworkService::toNetwork).toList();
    }

    public Optional<WifiNetwork> find(long id) {
        return Optional.ofNullable(id > 0 ? em.find(WifiNetworkEntity.class, id) : null)
                .map(WifiNetworkService::toNetwork);
    }

    /** @throws ApiError 404 */
    public WifiNetwork network(long id) {
        return find(id).orElseThrow(() -> ApiError.notFound("Network"));
    }

    /** @throws ApiError 400 (password does not suit the type), 409 {@code limit_reached} */
    public WifiNetwork create(WifiInput input) {
        // count under the module's lock row: two concurrent creates cannot both pass the limit
        jdbc.query("SELECT lock_name FROM wifi_lock WHERE lock_name = 'networks' FOR UPDATE", rs -> rs.getString(1));
        long count = em.createQuery("SELECT COUNT(n) FROM WifiNetworkEntity n", Long.class).getSingleResult();
        if (count >= MAX_NETWORKS) {
            throw ApiError.conflict("limit_reached", "At most " + MAX_NETWORKS + " networks are supported");
        }
        WifiNetworkEntity entity = new WifiNetworkEntity(clock.millis());
        apply(entity, input, null);
        em.persist(entity);
        em.flush();
        return toNetwork(entity);
    }

    /**
     * Updates the network if it is still at {@code expectedVersion} (the version the edit form was loaded with). The
     * row is locked first, so the version check and the write see the same state.
     *
     * @throws ConflictException if it was changed since (409 with the current network)
     * @throws ApiError 404 if it does not exist, 400 if the resulting password does not suit the type
     */
    public WifiNetwork update(long id, int expectedVersion, WifiInput input) {
        if (id <= 0 || jdbc.query("SELECT id FROM wifi_network WHERE id = ? FOR UPDATE", rs -> rs.getLong(1), id)
                .isEmpty()) {
            throw ApiError.notFound("Network");
        }
        WifiNetworkEntity entity = entity(id);
        em.refresh(entity); // the locked, committed state (the context may have loaded it before the lock)
        if (entity.getVersion() != expectedVersion) {
            throw new ConflictException(toNetwork(entity));
        }
        apply(entity, input, entity.getPasswordEncrypted());
        entity.setUpdatedMs(clock.millis());
        try {
            em.flush();
        } catch (OptimisticLockException e) {
            throw ApiError.notFound("Network");
        }
        return toNetwork(entity);
    }

    /**
     * Deletes the network. Widgets that show it keep their configuration and draw a "no network chosen" notice
     * until another one is chosen.
     *
     * @throws ApiError 404 (also when a concurrent request deleted it first), 409 {@code conflict} when a concurrent
     *                  update committed between reading and deleting (the client reloads and decides again)
     */
    public void delete(long id) {
        em.remove(entity(id));
        try {
            em.flush();
        } catch (OptimisticLockException e) {
            // the versioned DELETE matched no row: the row is gone or has a newer version. Read the committed state
            // (READ COMMITTED; the failed DELETE left the connection usable), the transaction rolls back anyway.
            boolean exists = jdbc.queryOne("SELECT id FROM wifi_network WHERE id = ?", rs -> rs.getLong(1), id)
                    .isPresent();
            if (exists) {
                throw ApiError.conflict("conflict", "The network was changed meanwhile; reload and try again");
            }
            throw ApiError.notFound("Network");
        }
    }

    @Override
    public CredentialsLookup credentials(long id) {
        WifiNetworkEntity entity = id > 0 ? em.find(WifiNetworkEntity.class, id) : null;
        if (entity == null) {
            return new CredentialsLookup.Missing();
        }
        Optional<WifiSecurity> security = WifiSecurity.parse(entity.getSecurity());
        if (security.isEmpty()) {
            return new CredentialsLookup.Unreadable();
        }
        String password = null;
        if (security.get().hasPassword()) {
            Optional<String> decrypted = decrypt(entity.getPasswordEncrypted());
            if (decrypted.isEmpty()) {
                return new CredentialsLookup.Unreadable();
            }
            password = decrypted.get();
        }
        return new CredentialsLookup.Found(entity.getName(),
                new WifiCredentials(entity.getSsid(), security.get(), password, entity.isHidden()));
    }

    /**
     * Writes the input into the entity. The resulting password is the new one ({@code SET}), the stored one
     * ({@code KEEP}, decrypted only to check that it suits the possibly changed type) or none ({@code CLEAR}, or an
     * open network); it is checked against the type before anything is written.
     *
     * @param storedEncrypted the stored password, {@code null} if there is none (or on create)
     */
    private void apply(WifiNetworkEntity entity, WifiInput input, String storedEncrypted) {
        WifiSecurity security = input.security();
        String encrypted;
        if (!security.hasPassword()) {
            if (input.passwordChange() == PasswordChange.SET) {
                throw ApiError.invalid("password: an open network (nopass) has no password");
            }
            encrypted = null;
        } else if (input.passwordChange() == PasswordChange.SET) {
            security.passwordProblem(input.password()).ifPresent(problem -> {
                throw ApiError.invalid("password: " + problem);
            });
            encrypted = cipher.encrypt(input.password());
        } else if (input.passwordChange() == PasswordChange.CLEAR || storedEncrypted == null) {
            throw ApiError.invalid("password: required for " + security.wireName());
        } else {
            Optional<String> stored = decrypt(storedEncrypted);
            if (stored.isEmpty()) {
                throw ApiError.invalid("password: the stored password cannot be read; please enter it again");
            }
            if (security.passwordProblem(stored.get()).isPresent()) {
                throw ApiError.invalid("password: the stored password does not suit " + security.wireName()
                        + "; please enter it again");
            }
            encrypted = storedEncrypted;
        }
        entity.setName(input.name());
        entity.setSsid(input.ssid());
        entity.setSecurity(security.wireName());
        entity.setPasswordEncrypted(encrypted);
        entity.setHidden(input.hidden());
    }

    private Optional<String> decrypt(String encrypted) {
        if (encrypted == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(cipher.decrypt(encrypted));
        } catch (SecretCipher.SecretException e) {
            return Optional.empty();
        }
    }

    private WifiNetworkEntity entity(long id) {
        WifiNetworkEntity entity = id > 0 ? em.find(WifiNetworkEntity.class, id) : null;
        if (entity == null) {
            throw ApiError.notFound("Network");
        }
        return entity;
    }

    private static WifiNetwork toNetwork(WifiNetworkEntity entity) {
        WifiSecurity security = WifiSecurity.parse(entity.getSecurity()).orElse(WifiSecurity.WPA);
        return new WifiNetwork(entity.getId(), entity.getName(), entity.getSsid(), security, entity.isHidden(),
                entity.getPasswordEncrypted() != null, entity.getVersion(), entity.getCreatedMs(),
                entity.getUpdatedMs());
    }
}
