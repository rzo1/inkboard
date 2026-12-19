package dev.inkboard.resolver;

import dev.inkboard.spi.net.AddressClassifier;
import dev.inkboard.spi.net.BlockReason;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.spi.InetAddressResolver;
import java.net.spi.InetAddressResolverProvider;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * JVM-wide address guard (JEP 418): wraps the built-in resolver and refuses every lookup whose answer contains an
 * address that is <b>never legitimate for any lookup of this server</b>: cloud metadata endpoints
 * ({@code 169.254.169.254}, {@code 100.100.100.200}, {@code 192.0.0.192}, {@code fd00:ec2::254}) and link-local
 * addresses ({@code 169.254.0.0/16}, {@code fe80::/10}), in every notation (IPv4-mapped, -compatible, -translated,
 * NAT64 incl. local-use, 6to4). The classification is the SPI's {@link AddressClassifier}, compiled unchanged into
 * this jar, so it is exactly the URL guard's.
 *
 * <p>Loopback, unspecified, unique-local IPv6 and private LAN answers pass for ordinary names on purpose: this layer
 * sees every lookup of the JVM, including the server's own infrastructure (the PostgreSQL service {@code db} that
 * Docker's DNS answers with an IPv6 ULA on a dual-stack network, {@code localhost} in development, LAN relays).
 * For names registered as <b>outbound fetch hosts</b> ({@link OutboundHosts}: the URL guard registers every host it
 * checks for a fetch) the full outbound policy of that check applies to every answer, so a rebinding answer of
 * loopback or a ULA between the URL check and the HTTP client's own connect-time lookup is refused as well.
 *
 * <p>Loaded by the system class loader through {@code META-INF/services}: the jar must be on the JVM class path
 * ({@code bin/setenv.sh} of the Inkboard TomEE distribution), not in {@code lib/} only. Depends on the JDK only.
 * {@code -Dinkboard.resolver.guard=off} switches it off (troubleshooting). Note: the JDK ignores resolver providers
 * entirely when {@code -Djdk.net.hosts.file} is set.
 *
 * <p>Self-check: the reserved name {@value #MARKER_HOST} (the {@code .invalid} TLD never resolves) is answered with
 * {@value #MARKER_ADDRESS}; the application logs at startup whether that works (constants duplicated in
 * {@code dev.inkboard.spi.net.ResolverGuard}).
 */
public final class GuardedResolverProvider extends InetAddressResolverProvider {

    public static final String MARKER_HOST = "inkboard-resolver-check.invalid";
    public static final String MARKER_ADDRESS = "192.0.2.84";
    public static final String SWITCH = "inkboard.resolver.guard";

    @Override
    public InetAddressResolver get(Configuration configuration) {
        InetAddressResolver builtin = configuration.builtinResolver();
        if ("off".equalsIgnoreCase(System.getProperty(SWITCH, ""))) {
            return builtin;
        }
        return new Guarded(builtin);
    }

    @Override
    public String name() {
        return "inkboard-guarded-resolver";
    }

    /** The guarding resolver; package-visible for tests with a stub built-in resolver. */
    static final class Guarded implements InetAddressResolver {

        private final InetAddressResolver delegate;
        private final InetAddress marker;

        Guarded(InetAddressResolver delegate) {
            this.delegate = delegate;
            try {
                this.marker = InetAddress.getByAddress(MARKER_HOST, new byte[] {(byte) 192, 0, 2, 84});
            } catch (UnknownHostException e) {
                throw new IllegalStateException(e);
            }
        }

        /**
         * Earlier signature (round 1: loopback switch and exempt own names). Both are gone: loopback and unique-local
         * answers always pass this layer; kept so callers built against it still get the same guard.
         */
        Guarded(InetAddressResolver delegate, boolean ignoredAllowLoopback, java.util.Set<String> ignoredOwnNames) {
            this(delegate);
        }

        @Override
        public Stream<InetAddress> lookupByName(String host, LookupPolicy lookupPolicy) throws UnknownHostException {
            if (MARKER_HOST.equalsIgnoreCase(host)) {
                return Stream.of(marker);
            }
            List<InetAddress> addresses = delegate.lookupByName(host, lookupPolicy).toList();
            for (InetAddress address : addresses) {
                if (blocked(address)) {
                    throw new UnknownHostException(host + ": resolves to a link-local or metadata address "
                            + "(blocked by the Inkboard resolver guard)");
                }
            }
            // outbound fetch hosts: the full policy of their URL check, also for every later (connect-time) answer
            for (InetAddress address : addresses) {
                Optional<BlockReason> refusal = OutboundHosts.refusal(host, address);
                if (refusal.isPresent()) {
                    throw new UnknownHostException(host + ": outbound fetch host resolves to a "
                            + refusal.get().name().toLowerCase(java.util.Locale.ROOT).replace('_', '-')
                            + " address (blocked by the Inkboard resolver guard)");
                }
            }
            return addresses.stream();
        }

        @Override
        public String lookupByAddress(byte[] addr) throws UnknownHostException {
            return delegate.lookupByAddress(addr);
        }
    }

    /** Cloud metadata or link-local address, in any notation ({@link AddressClassifier}). */
    static boolean blocked(InetAddress address) {
        Optional<BlockReason> reason = AddressClassifier.classify(address);
        return reason.isPresent()
                && (reason.get() == BlockReason.CLOUD_METADATA || reason.get() == BlockReason.LINK_LOCAL);
    }
}
