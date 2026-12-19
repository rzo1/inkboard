package dev.inkboard.core.auth;

import dev.inkboard.core.StartupTask;
import dev.inkboard.core.config.BootstrapConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Optional;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Makes sure the admin account exists when the server starts.
 *
 * <ul>
 *   <li>No account yet: it is created with the bootstrap password from MicroProfile Config
 *       ({@value #PROPERTY}, i.e. environment variable {@value #ENV_VARIABLE}). If none is
 *       configured, a random one is generated and logged <em>once</em> at WARN. Either way the
 *       password must be changed at the first login.</li>
 *   <li>Account exists and its password was never changed: a configured bootstrap password that
 *       differs is applied again. That is the way out if the generated password was lost.</li>
 *   <li>Password already changed: the configuration is ignored.</li>
 * </ul>
 * Apart from the generated password, no password is ever logged.
 */
@ApplicationScoped
public class AdminBootstrap implements StartupTask {

    public static final String PROPERTY = "inkboard.admin.bootstrap.password";
    public static final String ENV_VARIABLE = "INKBOARD_ADMIN_BOOTSTRAP_PASSWORD";

    /** Marker of the one log line that contains the generated password. */
    public static final String GENERATED_MESSAGE = "Generated bootstrap admin password: ";

    private static final Logger LOG = LogManager.getLogger(AdminBootstrap.class);
    /** No look-alikes (0/O, 1/l/I). */
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789";
    private static final int GENERATED_LENGTH = 20;

    @Inject
    private AdminAccountService accounts;

    @Inject
    private AuthService auth;

    @Inject
    private Clock clock;

    @Override
    public int order() {
        return 20;
    }

    @Override
    public void onStartup() {
        Optional<String> configured = BootstrapConfig.value(PROPERTY);
        Optional<AdminAccountService.Account> account = accounts.find();
        if (account.isEmpty()) {
            String password = configured.orElseGet(AdminBootstrap::generate);
            accounts.store(auth.hasher().hash(password), true, clock.millis());
            if (configured.isPresent()) {
                LOG.info("Admin account created with the bootstrap password from {}; it must be changed at the"
                        + " first login", ENV_VARIABLE);
            } else {
                LOG.warn("{} is not set. {}{} (shown only this once; it must be changed at the first login)",
                        ENV_VARIABLE, GENERATED_MESSAGE, password);
            }
        } else if (account.get().mustChangePassword() && configured.isPresent()
                && !auth.hasher().verify(configured.get(), account.get().passwordHash())) {
            accounts.store(auth.hasher().hash(configured.get()), true, clock.millis());
            LOG.info("The admin password was never changed: the bootstrap password from {} was applied again",
                    ENV_VARIABLE);
        }
    }

    static String generate() {
        SecureRandom random = new SecureRandom();
        StringBuilder password = new StringBuilder(GENERATED_LENGTH);
        for (int i = 0; i < GENERATED_LENGTH; i++) {
            password.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return password.toString();
    }
}
