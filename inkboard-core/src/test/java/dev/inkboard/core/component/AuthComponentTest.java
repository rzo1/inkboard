package dev.inkboard.core.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.core.auth.AdminAccountService;
import dev.inkboard.core.auth.AdminBootstrap;
import dev.inkboard.core.auth.AuthService;
import dev.inkboard.core.auth.SessionRegistry.Session;
import dev.inkboard.core.testsupport.CapturingAppender;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.core.web.ApiException;
import dev.inkboard.spi.db.Jdbc;
import jakarta.inject.Inject;
import org.apache.logging.log4j.Level;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/** Bootstrap admin, login, forced password change; the steps build on each other. */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class AuthComponentTest extends ComponentTestBase {

    @Inject
    private AuthService auth;

    @Inject
    private AdminAccountService accounts;

    @Inject
    private AdminBootstrap bootstrap;

    @Inject
    private Jdbc jdbc;

    @Test
    @Order(1)
    void theBootstrapPasswordCreatesTheAdminWhoMustChangeIt() {
        assertThat(accounts.find()).get().extracting(AdminAccountService.Account::mustChangePassword).isEqualTo(true);
        assertThat(accounts.find().orElseThrow().passwordHash()).startsWith("pbkdf2-sha256$")
                .doesNotContain(BOOTSTRAP_PASSWORD);
        assertThat(auth.mustChangePassword()).isTrue();
    }

    @Test
    @Order(2)
    void wrongPasswordsAreRefused() {
        assertThatThrownBy(() -> auth.login("wrong", "10.0.0.9"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(401));
        assertThatThrownBy(() -> auth.login(null, "10.0.0.9")).isInstanceOf(ApiException.class);
    }

    @Test
    @Order(3)
    void thePasswordChangeEndsTheForcedStateAndAllOtherSessions() {
        Session first = auth.login(BOOTSTRAP_PASSWORD, "10.0.0.1");
        Session second = auth.login(BOOTSTRAP_PASSWORD, "10.0.0.2");

        assertThatThrownBy(() -> auth.changePassword(first, "wrong", "new-password-1", "10.0.0.1"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(400);
                    assertThat(e.details()).containsExactly("currentPassword: invalid_credentials");
                });
        assertThatThrownBy(() -> auth.changePassword(first, BOOTSTRAP_PASSWORD, BOOTSTRAP_PASSWORD, "10.0.0.1"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo("validation_failed");
                    assertThat(e.details()).containsExactly("newPassword: password_unchanged");
                });
        auth.changePassword(first, BOOTSTRAP_PASSWORD, "new-password-1", "10.0.0.1");

        assertThat(auth.mustChangePassword()).isFalse();
        assertThat(auth.session(first.token())).isPresent();
        assertThat(auth.session(second.token())).isEmpty();
        assertThatThrownBy(() -> auth.login(BOOTSTRAP_PASSWORD, "10.0.0.3")).isInstanceOf(ApiException.class);
        assertThat(auth.login("new-password-1", "10.0.0.3")).isNotNull();
    }

    @Test
    @Order(4)
    void aChangedPasswordIsNotResetByTheBootstrapSettingOnTheNextStart() {
        bootstrap.onStartup();

        assertThat(auth.mustChangePassword()).isFalse();
        assertThat(auth.login("new-password-1", "10.0.0.4")).isNotNull();
    }

    @Test
    @Order(5)
    void withoutABootstrapSettingAPasswordIsGeneratedAndLoggedExactlyOnce() {
        // the parent pom keeps the shell's INKBOARD_ADMIN_BOOTSTRAP_PASSWORD out of the test JVM
        // (surefire excludedEnvironmentVariables), so clearing the system property means "not set"
        assertThat(System.getenv(AdminBootstrap.ENV_VARIABLE)).isNull();
        String saved = System.clearProperty(AdminBootstrap.PROPERTY);
        try (CapturingAppender log = CapturingAppender.attach()) {
            jdbc.update("DELETE FROM core_admin");

            bootstrap.onStartup();
            bootstrap.onStartup();

            var lines = log.entries().stream()
                    .filter(entry -> entry.message().contains(AdminBootstrap.GENERATED_MESSAGE)).toList();
            assertThat(lines).hasSize(1);
            assertThat(lines.getFirst().level()).isEqualTo(Level.WARN);
            String message = lines.getFirst().message();
            String password = message.substring(message.indexOf(AdminBootstrap.GENERATED_MESSAGE)
                    + AdminBootstrap.GENERATED_MESSAGE.length()).split(" ")[0];
            assertThat(password).hasSize(20).matches("[A-Za-z2-9]+");
            assertThat(auth.login(password, "10.0.0.5")).isNotNull();
            assertThat(auth.mustChangePassword()).isTrue();
        } finally {
            System.setProperty(AdminBootstrap.PROPERTY, saved);
        }
    }

    @Test
    @Order(6)
    void parallelWrongPasswordsFromOneClientCheckAtMostFivePasswords() throws Exception {
        int attempts = 20;
        var start = new java.util.concurrent.CountDownLatch(1);
        var statuses = new java.util.concurrent.ConcurrentLinkedQueue<Integer>();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(attempts)) {
            for (int i = 0; i < attempts; i++) {
                pool.submit(() -> {
                    start.await();
                    try {
                        auth.login("wrong-" + Thread.currentThread().threadId(), "10.0.0.66");
                        statuses.add(200);
                    } catch (ApiException e) {
                        statuses.add(e.status());
                    }
                    return null;
                });
            }
            start.countDown();
        }

        assertThat(statuses).hasSize(attempts);
        assertThat(statuses.stream().filter(status -> status == 401).count())
                .as("passwords actually checked").isLessThanOrEqualTo(5);
        assertThat(statuses.stream().filter(status -> status == 429).count()).isGreaterThanOrEqualTo(attempts - 5);
    }
}
