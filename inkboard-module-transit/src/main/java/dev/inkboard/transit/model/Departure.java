package dev.inkboard.transit.model;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * One departure, normalized across providers.
 *
 * @param tripId          provider trip id, may be {@code null}
 * @param plannedTime     scheduled departure (never {@code null})
 * @param estimatedTime   real-time forecast, {@code null} if the provider has no real-time value
 * @param cancelled       the departure is cancelled (trip or stop cancelled); cancelled departures stay on the board
 * @param realtime        the departure is covered by real-time data
 * @param plannedPlatform scheduled platform, short form ("2", "Hp2"); may be {@code null}
 * @param platform        current platform, short form; may be {@code null}
 * @param lineName        full line name as given by the provider, e.g. "R-Bahn MEX12"; may be {@code null}
 * @param lineNumber      line number / short name, e.g. "MEX12", "664"; may be {@code null}
 * @param product         normalized product class
 * @param productName     provider product name, e.g. "R-Bahn", "Bus"; may be {@code null}
 * @param destination     destination / direction text; may be {@code null}
 * @param destinationId   provider id of the destination stop; may be {@code null}
 * @param operator        operator name; may be {@code null}
 * @param stopPointId     id of the stop point / platform the departure leaves from,
 *                        e.g. {@code de:08125:1438:2:Hp2}; may be {@code null}
 * @param remarks         disruption messages and hints, never {@code null}
 * @param route           route text of the line as the provider gives it (VVS: "Tübingen - Stuttgart - Heilbronn"),
 *                        whole route incl. stops already passed, display only; may be {@code null}
 * @param via             names of the stops still <em>ahead</em> of this stop (before the destination), in route
 *                        order; empty if the provider does not say (EFA-BW never does). Used by the via filter.
 */
public record Departure(
        String tripId,
        Instant plannedTime,
        Instant estimatedTime,
        boolean cancelled,
        boolean realtime,
        String plannedPlatform,
        String platform,
        String lineName,
        String lineNumber,
        ProductClass product,
        String productName,
        String destination,
        String destinationId,
        String operator,
        String stopPointId,
        List<Remark> remarks,
        String route,
        List<String> via) {

    /**
     * An estimate further than this from the planned time is not real-time data but a broken value (one absurd
     * field, e.g. year +999999, would otherwise overflow {@link #delayMinutes()} and break the whole board): it
     * is ignored, the departure shows its planned time.
     */
    public static final Duration MAX_ESTIMATE_OFFSET = Duration.ofHours(24);

    public Departure {
        Objects.requireNonNull(plannedTime, "plannedTime");
        if (estimatedTime != null
                && Duration.between(plannedTime, estimatedTime).abs().compareTo(MAX_ESTIMATE_OFFSET) > 0) {
            estimatedTime = null;
        }
        product = product == null ? ProductClass.OTHER : product;
        remarks = remarks == null ? List.of() : List.copyOf(remarks);
        via = via == null ? List.of() : List.copyOf(via);
    }

    /** Best known departure time: the real-time estimate if known, else the planned time. */
    public Instant effectiveTime() {
        return estimatedTime != null ? estimatedTime : plannedTime;
    }

    /**
     * Delay in whole minutes (estimated minus planned, truncated towards zero; negative = early),
     * or {@code null} if there is no real-time estimate. Bounded by {@link #MAX_ESTIMATE_OFFSET}.
     */
    public Integer delayMinutes() {
        if (estimatedTime == null) {
            return null;
        }
        return Math.toIntExact(Duration.between(plannedTime, estimatedTime).toMinutes());
    }

    /** True if both platforms are known and differ (compared case-insensitively). */
    public boolean platformChanged() {
        return plannedPlatform != null && platform != null
                && !plannedPlatform.equalsIgnoreCase(platform);
    }

    /** Label for the board: the line number if present, else the line name, else the product name, else "?". */
    public String label() {
        if (lineNumber != null && !lineNumber.isBlank()) {
            return lineNumber;
        }
        if (lineName != null && !lineName.isBlank()) {
            return lineName;
        }
        return productName != null && !productName.isBlank() ? productName : "?";
    }

    /** Platform to display: current if known, else planned; may be {@code null}. */
    public String displayPlatform() {
        return platform != null ? platform : plannedPlatform;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        return new Builder().tripId(tripId).plannedTime(plannedTime).estimatedTime(estimatedTime)
                .cancelled(cancelled).realtime(realtime).plannedPlatform(plannedPlatform).platform(platform)
                .lineName(lineName).lineNumber(lineNumber).product(product).productName(productName)
                .destination(destination).destinationId(destinationId).operator(operator)
                .stopPointId(stopPointId).remarks(remarks).route(route).via(via);
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "Departure[%s %s -> %s planned=%s est=%s pl=%s%s%s]", product, label(),
                destination, plannedTime, estimatedTime, displayPlatform(), cancelled ? " CANCELLED" : "",
                platformChanged() ? " (planned " + plannedPlatform + ")" : "");
    }

    /** Mutable builder, used by the parsers and by tests. */
    public static final class Builder {
        private String tripId;
        private Instant plannedTime;
        private Instant estimatedTime;
        private boolean cancelled;
        private boolean realtime;
        private String plannedPlatform;
        private String platform;
        private String lineName;
        private String lineNumber;
        private ProductClass product = ProductClass.OTHER;
        private String productName;
        private String destination;
        private String destinationId;
        private String operator;
        private String stopPointId;
        private List<Remark> remarks = List.of();
        private String route;
        private List<String> via = List.of();

        private Builder() {
        }

        public Builder tripId(String v) { this.tripId = v; return this; }
        public Builder plannedTime(Instant v) { this.plannedTime = v; return this; }
        public Builder estimatedTime(Instant v) { this.estimatedTime = v; return this; }
        public Builder cancelled(boolean v) { this.cancelled = v; return this; }
        public Builder realtime(boolean v) { this.realtime = v; return this; }
        public Builder plannedPlatform(String v) { this.plannedPlatform = v; return this; }
        public Builder platform(String v) { this.platform = v; return this; }
        public Builder lineName(String v) { this.lineName = v; return this; }
        public Builder lineNumber(String v) { this.lineNumber = v; return this; }
        public Builder product(ProductClass v) { this.product = v; return this; }
        public Builder productName(String v) { this.productName = v; return this; }
        public Builder destination(String v) { this.destination = v; return this; }
        public Builder destinationId(String v) { this.destinationId = v; return this; }
        public Builder operator(String v) { this.operator = v; return this; }
        public Builder stopPointId(String v) { this.stopPointId = v; return this; }
        public Builder remarks(List<Remark> v) { this.remarks = v; return this; }
        public Builder route(String v) { this.route = v; return this; }
        public Builder via(List<String> v) { this.via = v; return this; }

        public Departure build() {
            return new Departure(tripId, plannedTime, estimatedTime, cancelled, realtime, plannedPlatform, platform,
                    lineName, lineNumber, product, productName, destination, destinationId, operator, stopPointId,
                    remarks, route, via);
        }
    }
}
