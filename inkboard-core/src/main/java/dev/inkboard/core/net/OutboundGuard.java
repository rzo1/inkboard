package dev.inkboard.core.net;

import dev.inkboard.core.config.BootstrapConfig;
import dev.inkboard.core.db.DatabaseConfig;
import dev.inkboard.spi.InkboardStarted;
import dev.inkboard.spi.net.HostResolver;
import dev.inkboard.spi.net.OutboundHostRegistry;
import dev.inkboard.spi.net.ResolverGuard;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Produces;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The one SSRF guard of the installation ({@link UrlGuard} from the SPI): every module that fetches a
 * user-supplied URL (calendar subscriptions, transit providers, ...) injects this bean, so all
 * outbound fetches follow the same policy.
 *
 * <p>Policy: {@link UrlGuardPolicy#DEFAULT} (private IPv4 LAN allowed, loopback, link-local, metadata
 * and unique-local IPv6 blocked). The bootstrap setting {@value #ALLOW_LOOPBACK}
 * ({@code INKBOARD_OUTBOUND_ALLOW_LOOPBACK}) additionally allows loopback addresses; it exists for the
 * end-to-end tests, which serve feeds from a stub server on {@code localhost}, is logged at WARN when
 * set, and is never set by the container image.
 *
 * <p>Second layer (M5): the JVM-wide JEP 418 resolver of the container ({@link ResolverGuard}) refuses every
 * lookup that answers with a cloud metadata or link-local address (the same classification as this policy,
 * {@code AddressClassifier}), so the address the HTTP client connects to is checked too (DNS rebinding to the
 * metadata endpoints). For other names, loopback, unique-local and LAN answers pass that layer, because it also
 * serves the server's own infrastructure lookups (database host, compose DNS). Hosts that passed this guard's check
 * are registered as outbound fetch hosts ({@link OutboundHostRegistry}); for them the resolver applies this policy to
 * every later answer, which closes connect-time rebinding to loopback or a ULA. The database host and the own host
 * name are declared exempt here, so a URL pointing at them can never change how the server reaches them. At startup
 * this bean logs whether that resolver is active.
 */
@ApplicationScoped
public class OutboundGuard {

    /** Bootstrap property (MicroProfile Config) that allows loopback targets. Tests only. */
    public static final String ALLOW_LOOPBACK = "inkboard.outbound.allow.loopback";

    /**
     * Bootstrap property of the database JDBC URL ({@code INKBOARD_DB_URL}), the one {@link DatabaseConfig} reads; its
     * host names are infrastructure, never fetch hosts.
     */
    public static final String DB_URL = DatabaseConfig.URL;

    private static final Pattern JDBC_AUTHORITY = Pattern.compile("^jdbc:[a-z0-9]+://([^/?;]*)",
            Pattern.CASE_INSENSITIVE);

    private static final Logger LOG = LogManager.getLogger(OutboundGuard.class);

    private UrlGuardPolicy policy;
    private UrlGuard guard;

    @PostConstruct
    void init() {
        boolean loopback = BootstrapConfig.value(ALLOW_LOOPBACK)
                .map(value -> value.toLowerCase(Locale.ROOT))
                .map(value -> value.equals("true") || value.equals("1") || value.equals("yes"))
                .orElse(false);
        policy = UrlGuardPolicy.DEFAULT.withLoopback(loopback);
        guard = new UrlGuard(policy, HostResolver.system());
        for (String host : infrastructureHosts()) {
            OutboundHostRegistry.exempt(host);
        }
        if (loopback) {
            LOG.warn("{} is set: outbound fetches may reach loopback addresses (meant for tests only)",
                    ALLOW_LOOPBACK);
        }
    }

    /** Startup self-check of the JVM-wide resolver guard: logs whether it is active. */
    void started(@Observes InkboardStarted event) {
        if (ResolverGuard.isActive()) {
            LOG.info("Outbound resolver guard active: lookups answering cloud metadata or link-local addresses are "
                    + "refused; outbound fetch hosts get the URL policy at connect time too (registry {})",
                    OutboundHostRegistry.available() ? "reachable" : "NOT reachable");
        } else {
            LOG.warn("Outbound resolver guard NOT active (inkboard-resolver.jar is not on the JVM class path, see "
                    + "bin/setenv.sh): only the URL check protects outbound fetches against DNS rebinding");
        }
    }

    /**
     * Names the server itself needs that must never get the outbound fetch policy at connect time: the database
     * host(s) of {@value #DB_URL} ({@code INKBOARD_DB_URL}; unset: {@link DatabaseConfig#DEFAULT_URL}) and the
     * machine's own host name ({@code localhost} is exempt in the registry itself).
     */
    static List<String> infrastructureHosts() {
        List<String> hosts = new ArrayList<>(
                jdbcHosts(BootstrapConfig.value(DB_URL).orElse(DatabaseConfig.DEFAULT_URL)));
        String own = System.getenv("HOSTNAME");
        if (own != null && !own.isBlank()) {
            hosts.add(own.strip());
        }
        return hosts;
    }

    /** Host names of a JDBC URL such as {@code jdbc:postgresql://db:5432,db2/inkboard} ({@code [db, db2]}). */
    static List<String> jdbcHosts(String url) {
        Matcher m = JDBC_AUTHORITY.matcher(url);
        if (!m.find()) {
            return List.of();
        }
        List<String> hosts = new ArrayList<>();
        for (String part : m.group(1).split(",")) {
            String authority = part.substring(part.lastIndexOf('@') + 1).strip();
            String host;
            if (authority.startsWith("[")) {
                int end = authority.indexOf(']');
                host = end > 0 ? authority.substring(1, end) : "";
            } else {
                int colon = authority.indexOf(':');
                host = colon >= 0 ? authority.substring(0, colon) : authority;
            }
            if (!host.isBlank()) {
                hosts.add(host);
            }
        }
        return hosts;
    }

    public UrlGuardPolicy policy() {
        return policy;
    }

    /**
     * The guard for modules: {@code @Inject UrlGuard guard;}. One immutable, thread-safe instance;
     * {@code @Dependent} because a final class cannot get a client proxy.
     */
    @Produces
    @Dependent
    public UrlGuard guard() {
        return guard;
    }
}
