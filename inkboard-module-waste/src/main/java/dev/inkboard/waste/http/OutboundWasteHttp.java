package dev.inkboard.waste.http;

import dev.inkboard.spi.net.http.OutboundHttpClient;
import dev.inkboard.spi.net.http.OutboundHttpException;
import dev.inkboard.spi.net.http.OutboundRequest;
import dev.inkboard.spi.net.http.OutboundResponse;
import java.util.Objects;

/** {@link WasteHttp} on the shared {@link OutboundHttpClient}; closing it aborts running fetches. */
public final class OutboundWasteHttp implements WasteHttp, AutoCloseable {

    private final OutboundHttpClient client;

    public OutboundWasteHttp(OutboundHttpClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    @Override
    public OutboundResponse execute(OutboundRequest request) throws OutboundHttpException {
        return client.execute(request);
    }

    @Override
    public void close() {
        client.close();
    }
}
