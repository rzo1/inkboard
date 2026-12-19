package dev.inkboard.transit.model;

/**
 * Normalized product class of a departure, independent of the provider.
 * The groups follow the filter options of the commute UI: bus, tram, S-Bahn, RB/RE, IC/ICE.
 */
public enum ProductClass {
    /** IC, ICE, EC, national and international trains. */
    LONG_DISTANCE_TRAIN,
    /** RB, RE, MEX, IRE and other regional trains. */
    REGIONAL_TRAIN,
    S_BAHN,
    U_BAHN,
    /** Tram, Straßenbahn, Stadtbahn. */
    TRAM,
    /** City, regional and express buses, rail replacement buses, on-demand buses. */
    BUS,
    FERRY,
    OTHER;

    /** True for heavy rail (long distance, regional, S-Bahn). */
    public boolean isTrain() {
        return this == LONG_DISTANCE_TRAIN || this == REGIONAL_TRAIN || this == S_BAHN;
    }
}
