package dev.inkboard.spi.net;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Optional;

/**
 * The one address classification of the installation, JDK-only: used by the {@link UrlGuard} (with a policy on top)
 * and compiled unchanged into the JVM-wide resolver guard ({@code inkboard-resolver.jar}, see the
 * {@code compile-resolver} execution of {@code inkboard-app/pom.xml}), so both layers agree on what is a metadata or
 * link-local address in every notation (IPv4-mapped, -compatible, -translated, NAT64 incl. local-use, 6to4) and
 * cannot drift apart. Depends on {@link BlockReason} only.
 */
public final class AddressClassifier {

    private AddressClassifier() {
    }

    /**
     * Classifies an address independently of any policy.
     *
     * @return empty for a public unicast address
     */
    public static Optional<BlockReason> classify(InetAddress address) {
        byte[] b = address.getAddress();
        if (address instanceof Inet4Address) {
            return classifyIpv4(b);
        }
        if (address instanceof Inet6Address) {
            return classifyIpv6(b);
        }
        return Optional.of(BlockReason.RESERVED);
    }

    private static Optional<BlockReason> classifyIpv4(byte[] b) {
        int a0 = b[0] & 0xff;
        int a1 = b[1] & 0xff;
        int a2 = b[2] & 0xff;
        int a3 = b[3] & 0xff;
        if (a0 == 0) {
            return Optional.of(BlockReason.UNSPECIFIED);
        }
        if (a0 == 127) {
            return Optional.of(BlockReason.LOOPBACK);
        }
        if (a0 == 169 && a1 == 254) {
            return Optional.of(a2 == 169 && a3 == 254 ? BlockReason.CLOUD_METADATA : BlockReason.LINK_LOCAL);
        }
        // well-known metadata literals outside 169.254/16, checked before the ranges that contain them (which a
        // policy may allow): 100.100.100.200 (Alibaba Cloud, inside 100.64/10) and 192.0.0.192 (Oracle Cloud,
        // inside 192.0.0/24); the JVM-wide resolver guard refuses the same set
        if ((a0 == 100 && a1 == 100 && a2 == 100 && a3 == 200) || (a0 == 192 && a1 == 0 && a2 == 0 && a3 == 192)) {
            return Optional.of(BlockReason.CLOUD_METADATA);
        }
        if (a0 >= 224 && a0 <= 239) {
            return Optional.of(BlockReason.MULTICAST);
        }
        if (a0 >= 240) {
            return Optional.of(BlockReason.RESERVED);
        }
        // special purpose, never a public server: 192.0.0.0/24 IETF protocol assignments (includes
        // 192.0.0.192, a cloud metadata address) and 198.18.0.0/15 benchmarking (RFC 2544)
        if ((a0 == 192 && a1 == 0 && a2 == 0) || (a0 == 198 && (a1 == 18 || a1 == 19))) {
            return Optional.of(BlockReason.RESERVED);
        }
        if (a0 == 10
                || (a0 == 172 && a1 >= 16 && a1 <= 31)
                || (a0 == 192 && a1 == 168)
                || (a0 == 100 && a1 >= 64 && a1 <= 127)) {
            return Optional.of(BlockReason.PRIVATE_NETWORK);
        }
        return Optional.empty();
    }

    private static boolean allZero(byte[] b, int from, int to) {
        for (int i = from; i < to; i++) {
            if (b[i] != 0) {
                return false;
            }
        }
        return true;
    }

    private static Optional<BlockReason> classifyIpv6(byte[] b) {
        boolean firstTenZero = true;
        for (int i = 0; i < 10; i++) {
            if (b[i] != 0) {
                firstTenZero = false;
                break;
            }
        }
        if (firstTenZero) {
            int w5 = ((b[10] & 0xff) << 8) | (b[11] & 0xff);
            if (w5 == 0xffff) {
                // IPv4-mapped ::ffff:a.b.c.d
                return classifyIpv4(new byte[] {b[12], b[13], b[14], b[15]});
            }
            if (w5 == 0) {
                boolean allZero = b[12] == 0 && b[13] == 0 && b[14] == 0;
                if (allZero && b[15] == 0) {
                    return Optional.of(BlockReason.UNSPECIFIED);
                }
                if (allZero && b[15] == 1) {
                    return Optional.of(BlockReason.LOOPBACK);
                }
                // deprecated IPv4-compatible ::a.b.c.d
                return classifyIpv4(new byte[] {b[12], b[13], b[14], b[15]});
            }
        }
        // IPv4-translated ::ffff:0:a.b.c.d (RFC 2765)
        if (allZero(b, 0, 8) && (b[8] & 0xff) == 0xff && (b[9] & 0xff) == 0xff && b[10] == 0 && b[11] == 0) {
            return classifyIpv4(new byte[] {b[12], b[13], b[14], b[15]});
        }
        // local-use NAT64 prefix 64:ff9b:1::/48 (RFC 8215): the operator picks the prefix length, so
        // check the /96 position (last 32 bits) and the RFC 6052 /48 position (bits 48..63, 72..87)
        if (b[0] == 0x00 && b[1] == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b
                && b[4] == 0x00 && b[5] == 0x01) {
            byte[] at96 = {b[12], b[13], b[14], b[15]};
            byte[] at48 = {b[6], b[7], b[9], b[10]};
            boolean has48 = !allZero(at48, 0, 4);
            // the unused position is all zero; it is no 0.0.0.0 target, so only judge the filled one(s)
            Optional<BlockReason> last32 = has48 && allZero(at96, 0, 4) ? Optional.empty() : classifyIpv4(at96);
            return last32.isPresent() || !has48 ? last32 : classifyIpv4(at48);
        }
        int first = b[0] & 0xff;
        int second = b[1] & 0xff;
        // fd00:ec2::254, the AWS IPv6 metadata endpoint (inside unique-local fc00::/7, which a policy may allow)
        if (first == 0xfd && second == 0x00 && (b[2] & 0xff) == 0x0e && (b[3] & 0xff) == 0xc2 && allZero(b, 4, 14)
                && (b[14] & 0xff) == 0x02 && (b[15] & 0xff) == 0x54) {
            return Optional.of(BlockReason.CLOUD_METADATA);
        }
        if (first == 0xff) {
            return Optional.of(BlockReason.MULTICAST);
        }
        if (first == 0xfe && (second & 0xc0) == 0x80) {
            return Optional.of(BlockReason.LINK_LOCAL);
        }
        if (first == 0xfe && (second & 0xc0) == 0xc0) {
            return Optional.of(BlockReason.UNIQUE_LOCAL);
        }
        if ((first & 0xfe) == 0xfc) {
            return Optional.of(BlockReason.UNIQUE_LOCAL);
        }
        // NAT64 well-known prefix 64:ff9b::/96 embeds an IPv4 address in the last 32 bits
        if (first == 0x00 && second == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b) {
            boolean zeros = true;
            for (int i = 4; i < 12; i++) {
                zeros &= b[i] == 0;
            }
            if (zeros) {
                return classifyIpv4(new byte[] {b[12], b[13], b[14], b[15]});
            }
        }
        // 6to4 2002::/16 embeds an IPv4 address in bits 16..47
        if (first == 0x20 && second == 0x02) {
            return classifyIpv4(new byte[] {b[2], b[3], b[4], b[5]});
        }
        return Optional.empty();
    }
}
