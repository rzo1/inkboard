package dev.inkboard.calendar.testsupport;

import dev.inkboard.spi.net.HostResolver;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** DNS without network: fixed answers per host name, IP literals parsed locally. */
public final class FakeResolver implements HostResolver {

    private final Map<String, List<InetAddress>> answers = new HashMap<>();

    public FakeResolver answer(String host, String... addresses) {
        answers.put(host, java.util.Arrays.stream(addresses).map(InetAddress::ofLiteral).toList());
        return this;
    }

    @Override
    public List<InetAddress> resolve(String host) throws UnknownHostException {
        List<InetAddress> fixed = answers.get(host);
        if (fixed != null) {
            return fixed;
        }
        try {
            return List.of(InetAddress.ofLiteral(host));
        } catch (IllegalArgumentException e) {
            throw new UnknownHostException(host);
        }
    }
}
