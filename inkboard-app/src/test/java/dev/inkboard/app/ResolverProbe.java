package dev.inkboard.app;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.spi.InetAddressResolver;
import java.net.spi.InetAddressResolverProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Started in its own JVM by {@link ResolverGuardIT}. Two modes:
 * <ul>
 *   <li>{@code jvm name...}: resolves each name with the JVM-wide resolver ({@link InetAddress#getAllByName}).</li>
 *   <li>{@code hosts <file> name...}: loads the {@link InetAddressResolverProvider} registered on the class path via
 *       {@link ServiceLoader} (exactly as the JDK does at the first lookup) and lets it wrap a built-in resolver that
 *       answers from the hosts file. Needed because the JDK ignores resolver providers entirely as soon as
 *       {@code -Djdk.net.hosts.file} is set, so a fake DNS answer of 169.254.169.254 cannot be fed to the JVM-wide
 *       resolver any other way.</li>
 * </ul>
 * In hosts mode a name written as {@code +name} is first registered as an outbound fetch host with the default
 * policy (as {@code UrlGuard.check} does through {@code OutboundHostRegistry}).
 * Prints {@code name=addresses} or {@code name=BLOCKED: message} per name; {@code provider=<name>|none} first in
 * hosts mode.
 */
public final class ResolverProbe {

    private ResolverProbe() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length > 0 && "hosts".equals(args[0])) {
            Map<String, InetAddress> hosts = readHosts(Path.of(args[1]));
            InetAddressResolver builtin = new HostsResolver(hosts);
            InetAddressResolverProvider provider = ServiceLoader.load(InetAddressResolverProvider.class)
                    .findFirst().orElse(null);
            System.out.println("provider=" + (provider == null ? "none" : provider.name()));
            InetAddressResolver resolver = provider == null ? builtin : provider.get(configuration(builtin));
            for (String arg : Arrays.copyOfRange(args, 2, args.length)) {
                String name = arg;
                if (arg.startsWith("+")) {
                    // registered as an outbound fetch host (as UrlGuard.check does), default policy
                    name = arg.substring(1);
                    register(name);
                }
                try {
                    print(name, resolver.lookupByName(name, InetAddressResolver.LookupPolicy.of(
                            InetAddressResolver.LookupPolicy.IPV4)).toList());
                } catch (UnknownHostException e) {
                    System.out.println(name + "=BLOCKED: " + e.getMessage());
                }
            }
            return;
        }
        for (String name : Arrays.copyOfRange(args, 1, args.length)) {
            try {
                print(name, List.of(InetAddress.getAllByName(name)));
            } catch (UnknownHostException e) {
                System.out.println(name + "=BLOCKED: " + e.getMessage());
            }
        }
    }

    private static void register(String name) {
        try {
            Class.forName("dev.inkboard.resolver.OutboundHosts")
                    .getMethod("register", String.class, boolean.class, boolean.class, boolean.class)
                    .invoke(null, name, true, false, false);
        } catch (ReflectiveOperationException e) {
            System.out.println(name + "=NO REGISTRY: " + e);
        }
    }

    private static void print(String name, List<InetAddress> addresses) {
        System.out.println(name + "=" + addresses.stream().map(InetAddress::getHostAddress)
                .collect(Collectors.joining(",")));
    }

    private static Map<String, InetAddress> readHosts(Path file) throws IOException {
        Map<String, InetAddress> hosts = new HashMap<>();
        for (String line : Files.readAllLines(file)) {
            String[] parts = line.trim().split("\\s+");
            if (parts.length == 2) {
                // a literal address: no lookup involved
                hosts.put(parts[1], InetAddress.getByName(parts[0]));
            }
        }
        return hosts;
    }

    private record HostsResolver(Map<String, InetAddress> hosts) implements InetAddressResolver {

        @Override
        public Stream<InetAddress> lookupByName(String host, LookupPolicy lookupPolicy) throws UnknownHostException {
            InetAddress address = hosts.get(host);
            if (address == null) {
                throw new UnknownHostException(host + ": not in the hosts file");
            }
            return Stream.of(address);
        }

        @Override
        public String lookupByAddress(byte[] addr) throws UnknownHostException {
            throw new UnknownHostException("no reverse lookup");
        }
    }

    /**
     * The JDK's own {@code Configuration} implementation (the interface is sealed); reachable because
     * {@link ResolverGuardIT} starts this JVM with {@code --add-exports java.base/sun.net=ALL-UNNAMED}.
     */
    private static InetAddressResolverProvider.Configuration configuration(InetAddressResolver builtin) {
        try {
            Supplier<String> localHost = () -> "localhost";
            return (InetAddressResolverProvider.Configuration) Class.forName("sun.net.ResolverProviderConfiguration")
                    .getConstructor(InetAddressResolver.class, Supplier.class).newInstance(builtin, localHost);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
