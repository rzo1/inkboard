package dev.inkboard.waste.http;

import dev.inkboard.spi.net.http.OutboundHttpException;
import dev.inkboard.spi.net.http.OutboundRequest;
import dev.inkboard.spi.net.http.OutboundResponse;

/**
 * The module's outbound HTTP: in production {@link OutboundWasteHttp} on the shared {@code OutboundHttpClient} of the
 * SPI (SSRF guard on every hop, one deadline over the whole exchange including the body); tests replace it.
 */
public interface WasteHttp {

    OutboundResponse execute(OutboundRequest request) throws OutboundHttpException;
}
