package dev.inkboard.core.auth;

import dev.inkboard.core.CoreModule;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;
import java.util.Optional;

/** Database access to the single admin account. Container-managed transactions. */
@ApplicationScoped
@Transactional
public class AdminAccountService {

    /**
     * @param passwordHash       PBKDF2 hash, see {@link PasswordHasher}
     * @param mustChangePassword true until the bootstrap password was replaced
     */
    public record Account(String passwordHash, boolean mustChangePassword) {
        /** Never prints the hash. */
        @Override
        public String toString() {
            return "Account[passwordHash=***, mustChangePassword=" + mustChangePassword + "]";
        }
    }

    @PersistenceContext(unitName = CoreModule.PERSISTENCE_UNIT)
    private EntityManager em;

    public Optional<Account> find() {
        AdminEntity entity = em.find(AdminEntity.class, AdminEntity.ID);
        return entity == null ? Optional.empty()
                : Optional.of(new Account(entity.getPasswordHash(), entity.isMustChangePassword()));
    }

    /** Creates the account, or replaces the password of the existing one. */
    public void store(String passwordHash, boolean mustChangePassword, long nowMs) {
        AdminEntity entity = em.find(AdminEntity.class, AdminEntity.ID);
        if (entity == null) {
            em.persist(new AdminEntity(passwordHash, mustChangePassword, nowMs));
        } else {
            entity.setPasswordHash(passwordHash);
            entity.setMustChangePassword(mustChangePassword);
            entity.setPasswordChangedMs(mustChangePassword ? null : nowMs);
        }
    }
}
