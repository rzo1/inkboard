package dev.inkboard.spi.net;

import java.net.InetAddress;
import java.util.Optional;

/**
 * What {@link UrlGuard} lets through besides public addresses. The link-local range, the cloud
 * metadata address, unspecified, multicast and reserved addresses are always blocked.
 *
 * <p>The policy is also the seam for a JVM-wide address check: {@link #refusal(InetAddress)} judges
 * one resolved address on its own, so a future {@code InetAddressResolverProvider} (JEP 418, planned
 * with the transit module) can apply exactly the same rules to every lookup result of an outbound
 * fetch, without going through a URL.
 *
 * @param allowPrivateNetworks  private IPv4 ranges ({@code 10/8}, {@code 172.16/12}, {@code 192.168/16},
 *                              {@code 100.64/10}). Default {@code true}: a self-hosted mail/CalDAV server
 *                              (mailcow) often sits on the same LAN as Inkboard.
 * @param allowUniqueLocalIpv6  unique-local IPv6 {@code fc00::/7} (and site-local {@code fec0::/10}).
 *                              Default {@code false}.
 * @param allowLoopback         loopback {@code 127/8} and {@code ::1}. Default {@code false}. Only for
 *                              tests against a local stub server; the core enables it from the
 *                              bootstrap setting {@code inkboard.outbound.allow.loopback} and logs a
 *                              warning, the container image never sets it.
 */
public record UrlGuardPolicy(boolean allowPrivateNetworks, boolean allowUniqueLocalIpv6, boolean allowLoopback) {

    /** Private IPv4 LAN allowed, unique-local IPv6 and loopback blocked. */
    public static final UrlGuardPolicy DEFAULT = new UrlGuardPolicy(true, false, false);

    /** Public addresses only. */
    public static final UrlGuardPolicy PUBLIC_ONLY = new UrlGuardPolicy(false, false, false);

    /** Loopback blocked. */
    public UrlGuardPolicy(boolean allowPrivateNetworks, boolean allowUniqueLocalIpv6) {
        this(allowPrivateNetworks, allowUniqueLocalIpv6, false);
    }

    /** The same policy with loopback allowed or not. */
    public UrlGuardPolicy withLoopback(boolean allowed) {
        return new UrlGuardPolicy(allowPrivateNetworks, allowUniqueLocalIpv6, allowed);
    }

    /** Whether an address of this class may be contacted under this policy. */
    public boolean allows(BlockReason reason) {
        return switch (reason) {
            case PRIVATE_NETWORK -> allowPrivateNetworks;
            case UNIQUE_LOCAL -> allowUniqueLocalIpv6;
            case LOOPBACK -> allowLoopback;
            default -> false;
        };
    }

    /**
     * Judges one resolved address.
     *
     * @return the reason the address must not be contacted, or empty if it may
     */
    public Optional<BlockReason> refusal(InetAddress address) {
        Optional<BlockReason> reason = UrlGuard.classify(address);
        return reason.isPresent() && !allows(reason.get()) ? reason : Optional.empty();
    }
}
