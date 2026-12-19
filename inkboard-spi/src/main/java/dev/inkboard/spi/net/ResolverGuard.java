package dev.inkboard.spi.net;

import java.net.InetAddress;
import java.net.UnknownHostException;

/**
 * Self-check of the JVM-wide address guard (JEP 418 {@code InetAddressResolverProvider}
 * {@code dev.inkboard.resolver.GuardedResolverProvider}, a small jar on the JVM class path of the
 * container, built by {@code inkboard-app}). That provider refuses every name lookup whose answer
 * contains a link-local or cloud metadata address, for <em>every</em> lookup of the JVM, so the address
 * the HTTP client connects to is checked as well, not only the one {@link UrlGuard} saw (DNS rebinding).
 *
 * <p>The provider answers the reserved name {@value #MARKER_HOST} (the {@code .invalid} top-level
 * domain never resolves in DNS) with {@value #MARKER_ADDRESS}; without the provider the lookup fails.
 * The constants are duplicated in the provider, which must not depend on anything (it is loaded by the
 * system class loader before the application exists).
 */
public final class ResolverGuard {

    public static final String MARKER_HOST = "inkboard-resolver-check.invalid";
    public static final String MARKER_ADDRESS = "192.0.2.84";

    private static volatile Boolean active;

    private ResolverGuard() {
    }

    /** Whether the guarded resolver answers the marker name (checked once per JVM). */
    public static boolean isActive() {
        Boolean known = active;
        if (known == null) {
            known = probe();
            active = known;
        }
        return known;
    }

    private static boolean probe() {
        try {
            for (InetAddress address : InetAddress.getAllByName(MARKER_HOST)) {
                if (MARKER_ADDRESS.equals(address.getHostAddress())) {
                    return true;
                }
            }
            return false;
        } catch (UnknownHostException | SecurityException e) {
            return false;
        }
    }
}
