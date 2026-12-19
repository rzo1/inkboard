package dev.inkboard.spi.net;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Bridge to the JVM-wide registry of outbound fetch host names in the resolver jar
 * ({@code dev.inkboard.resolver.OutboundHosts}, on the JVM class path of the container). The registry is reached
 * reflectively through this class's loader and its parents, so the web application and the resolver guard share the
 * one instance of the JVM; without the resolver jar (unit tests, a plain JVM) every call is a no-op.
 *
 * <p>{@link UrlGuard#check} registers every host it checks for a fetch, with its policy; the resolver guard then
 * applies that policy to every later answer for the name (connect-time DNS rebinding). Infrastructure names are
 * declared with {@link #exempt} (the core does that for the database host and the own host name) and never
 * registered.
 */
public final class OutboundHostRegistry {

    static final String CLASS_NAME = "dev.inkboard.resolver.OutboundHosts";

    private static final MethodHandle REGISTER;
    private static final MethodHandle EXEMPT;

    static {
        MethodHandle register = null;
        MethodHandle exempt = null;
        try {
            Class<?> type = Class.forName(CLASS_NAME, true, OutboundHostRegistry.class.getClassLoader());
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            register = lookup.findStatic(type, "register", MethodType.methodType(void.class, String.class,
                    boolean.class, boolean.class, boolean.class));
            exempt = lookup.findStatic(type, "exempt", MethodType.methodType(void.class, String.class));
        } catch (ReflectiveOperationException | LinkageError | SecurityException e) {
            // no resolver jar: nothing to register with
        }
        REGISTER = register;
        EXEMPT = exempt;
    }

    private OutboundHostRegistry() {
    }

    /** Whether the resolver jar's registry is reachable from here. */
    public static boolean available() {
        return REGISTER != null;
    }

    /** Registers a host about to be fetched from, with the policy of its URL check. */
    public static void register(String host, UrlGuardPolicy policy) {
        if (REGISTER == null || host == null || host.isBlank()) {
            return;
        }
        try {
            REGISTER.invokeExact(host, policy.allowPrivateNetworks(), policy.allowUniqueLocalIpv6(),
                    policy.allowLoopback());
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    /** Declares an infrastructure name (database host, own host name) that is never registered. */
    public static void exempt(String host) {
        if (EXEMPT == null || host == null || host.isBlank()) {
            return;
        }
        try {
            EXEMPT.invokeExact(host);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
