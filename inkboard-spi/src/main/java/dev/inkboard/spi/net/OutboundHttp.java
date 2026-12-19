package dev.inkboard.spi.net;

/** Common values of the modules' outbound HTTP requests. */
public final class OutboundHttp {

    /**
     * The neutral User-Agent of outbound requests (no host, no version details beyond the product), in the common
     * "Mozilla/5.0 (compatible; product)" crawler form: abfall.io (Landkreis Heilbronn waste calendars) filters
     * agents and answered 403 to the former "Inkboard/0.1 (self-hosted e-ink dashboard)", curl and the JDK's own,
     * but 200 to this form (checked 2026-12-19). It still names Inkboard; it does not pretend to be a browser.
     */
    public static final String USER_AGENT = "Mozilla/5.0 (compatible; Inkboard/0.1; self-hosted e-ink dashboard)";

    private OutboundHttp() {
    }
}
