package dev.inkboard.resolver;

import dev.inkboard.spi.net.AddressClassifier;
import dev.inkboard.spi.net.BlockReason;
import java.net.InetAddress;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Host names the application fetches from on behalf of user configuration (calendar, provider hosts), each with the
 * outbound policy its URL check used. For these names the resolver guard applies that full policy to every
 * connect-time answer (loopback, unspecified, unique-local refused unless the policy allows them), so a rebinding
 * answer after the URL check is refused too. All other names (the database host {@code db}, {@code localhost},
 * relays) are never registered and keep resolving normally.
 *
 * <p>Lives in the resolver jar on the JVM class path, so there is exactly one instance per JVM: the web application
 * (whose own class loader does not contain this class) reaches it through its parent class loaders, reflectively,
 * via {@code dev.inkboard.spi.net.OutboundHostRegistry}. The public API uses JDK types only. Names are lower-cased
 * with one trailing dot removed; the registry keeps the most recently used {@value #MAX_NAMES} names (LRU) and is
 * thread-safe. Names declared infrastructure ({@link #exempt}) are never registered.
 */
public final class OutboundHosts {

    /** Upper bound of registered names; the least recently used name is dropped first. */
    public static final int MAX_NAMES = 1024;

    private record Policy(boolean allowPrivateNetworks, boolean allowUniqueLocalIpv6, boolean allowLoopback) {
    }

    private static final Map<String, Policy> NAMES = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Policy> eldest) {
            return size() > MAX_NAMES;
        }
    };

    private static final Set<String> EXEMPT = ConcurrentHashMap.newKeySet();

    static {
        EXEMPT.add("localhost");
    }

    private OutboundHosts() {
    }

    /**
     * Registers a host name that is about to be fetched from, with the policy of its URL check. No-op for blank
     * names and for exempt infrastructure names.
     */
    public static void register(String host, boolean allowPrivateNetworks, boolean allowUniqueLocalIpv6,
            boolean allowLoopback) {
        String name = normalize(host);
        if (name.isEmpty() || EXEMPT.contains(name)) {
            return;
        }
        synchronized (NAMES) {
            NAMES.put(name, new Policy(allowPrivateNetworks, allowUniqueLocalIpv6, allowLoopback));
        }
    }

    /**
     * Declares an infrastructure name (database host, own host name): it is removed and never registered, so its
     * lookups keep the base guard only, even if a user also enters it as a fetch URL (that URL is still refused by
     * the URL guard at check time if its answer is not allowed).
     */
    public static void exempt(String host) {
        String name = normalize(host);
        if (name.isEmpty()) {
            return;
        }
        EXEMPT.add(name);
        synchronized (NAMES) {
            NAMES.remove(name);
        }
    }

    /** Whether the name is registered as an outbound fetch host (tests, diagnostics). */
    public static boolean isRegistered(String host) {
        synchronized (NAMES) {
            return NAMES.containsKey(normalize(host));
        }
    }

    /** Number of registered names (tests). */
    public static int size() {
        synchronized (NAMES) {
            return NAMES.size();
        }
    }

    /** Removes all registrations and exemptions except {@code localhost} (tests). */
    public static void clear() {
        synchronized (NAMES) {
            NAMES.clear();
        }
        EXEMPT.clear();
        EXEMPT.add("localhost");
    }

    /**
     * The outbound policy's refusal for an answer of a registered name: empty if the name is not registered or the
     * address is allowed by its policy.
     */
    static Optional<BlockReason> refusal(String host, InetAddress address) {
        Policy policy;
        synchronized (NAMES) {
            policy = NAMES.get(normalize(host));
        }
        if (policy == null) {
            return Optional.empty();
        }
        Optional<BlockReason> reason = AddressClassifier.classify(address);
        if (reason.isEmpty()) {
            return reason;
        }
        boolean allowed = switch (reason.get()) { // as UrlGuardPolicy.allows
            case PRIVATE_NETWORK -> policy.allowPrivateNetworks();
            case UNIQUE_LOCAL -> policy.allowUniqueLocalIpv6();
            case LOOPBACK -> policy.allowLoopback();
            default -> false;
        };
        return allowed ? Optional.empty() : reason;
    }

    static String normalize(String host) {
        if (host == null) {
            return "";
        }
        String name = host.strip().toLowerCase(Locale.ROOT);
        if (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1);
        }
        return name;
    }
}
