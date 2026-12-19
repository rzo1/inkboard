package dev.inkboard.spi.net;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

/** Name resolution used by {@link UrlGuard}; replaceable so that tests never touch DNS. */
@FunctionalInterface
public interface HostResolver {

    /**
     * @param host a host name or an IP literal (IPv6 without brackets)
     * @return all addresses of the host, never empty
     */
    List<InetAddress> resolve(String host) throws UnknownHostException;

    /**
     * The JVM resolver ({@link InetAddress#getAllByName}). It shares the JVM-wide address cache with
     * {@code java.net.http.HttpClient}, see {@link UrlGuard} on DNS rebinding.
     */
    static HostResolver system() {
        return host -> List.of(InetAddress.getAllByName(host));
    }
}
