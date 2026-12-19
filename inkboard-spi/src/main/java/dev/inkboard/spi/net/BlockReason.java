package dev.inkboard.spi.net;

/**
 * Why {@link UrlGuard} refused a URL. Stable names, meant to be mapped to localized messages in the UI
 * ("Test connection").
 */
public enum BlockReason {

    /** Not an absolute {@code http} or {@code https} URL. */
    SCHEME,
    /** The URL has no usable host part. */
    NO_HOST,
    /** The URL contains {@code user:password@}; credentials belong in the dedicated fields. */
    CREDENTIALS_IN_URL,
    /** The host name could not be resolved, so it could not be checked. */
    UNKNOWN_HOST,
    /** {@code 0.0.0.0/8} or {@code ::}. */
    UNSPECIFIED,
    /** {@code 127.0.0.0/8} or {@code ::1}. */
    LOOPBACK,
    /**
     * A cloud instance metadata endpoint: {@code 169.254.169.254}, {@code 100.100.100.200} (Alibaba),
     * {@code 192.0.0.192} (Oracle), {@code fd00:ec2::254} (AWS IPv6), also in IPv4-mapped/NAT64 notations.
     * Never allowed by any policy.
     */
    CLOUD_METADATA,
    /** {@code 169.254.0.0/16} or {@code fe80::/10}. */
    LINK_LOCAL,
    /** {@code 224.0.0.0/4} or {@code ff00::/8}. */
    MULTICAST,
    /** {@code 255.255.255.255} and the reserved range {@code 240.0.0.0/4}. */
    RESERVED,
    /** Unique-local IPv6 {@code fc00::/7} and the deprecated site-local {@code fec0::/10}. */
    UNIQUE_LOCAL,
    /** Private IPv4 ranges {@code 10/8}, {@code 172.16/12}, {@code 192.168/16} and carrier-grade NAT {@code 100.64/10}. */
    PRIVATE_NETWORK
}
