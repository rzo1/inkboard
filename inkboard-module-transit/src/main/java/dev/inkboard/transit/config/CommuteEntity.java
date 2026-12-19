package dev.inkboard.transit.config;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * One commute: row of {@code transit_commute}. Persons and windows are child rows written with the JDBC helper
 * ({@link CommuteService}); the filter lists are newline-separated values.
 */
@Entity
@Table(name = "transit_commute")
public class CommuteEntity {

    /**
     * Column length of the newline-joined filter lists (V2): {@code CommuteInput} allows 20 entries of 100
     * characters, i.e. at most 2019 characters joined.
     */
    public static final int FILTER_LENGTH = 2100;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "provider_id", nullable = false, length = 32)
    private String providerId;

    @Column(name = "stop_id", nullable = false, length = 100)
    private String stopId;

    @Column(name = "stop_name", nullable = false, length = 200)
    private String stopName;

    @Column(name = "dest_filter", nullable = false, length = CommuteEntity.FILTER_LENGTH)
    private String destinations;

    @Column(name = "via_filter", nullable = false, length = CommuteEntity.FILTER_LENGTH)
    private String via;

    @Column(name = "line_filter", nullable = false, length = CommuteEntity.FILTER_LENGTH)
    private String lines;

    @Column(name = "product_filter", nullable = false, length = 200)
    private String products;

    @Column(name = "platform_filter", nullable = false, length = CommuteEntity.FILTER_LENGTH)
    private String platforms;

    @Column(name = "walking_minutes", nullable = false)
    private int walkingMinutes;

    @Column(name = "max_rows", nullable = false)
    private int maxRows;

    @Column(name = "lead_minutes", nullable = false)
    private int leadMinutes;

    @Column(name = "refresh_minutes", nullable = false)
    private int refreshMinutes;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    /** Optimistic version: the API's {@code version}, incremented by every update (M9 final review). */
    @Version
    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "created_ms", nullable = false)
    private long createdMs;

    @Column(name = "updated_ms", nullable = false)
    private long updatedMs;

    protected CommuteEntity() {
        // JPA
    }

    public CommuteEntity(long createdMs) {
        this.createdMs = createdMs;
        this.updatedMs = createdMs;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getProviderId() {
        return providerId;
    }

    public void setProviderId(String providerId) {
        this.providerId = providerId;
    }

    public String getStopId() {
        return stopId;
    }

    public void setStopId(String stopId) {
        this.stopId = stopId;
    }

    public String getStopName() {
        return stopName;
    }

    public void setStopName(String stopName) {
        this.stopName = stopName;
    }

    public String getDestinations() {
        return destinations;
    }

    public void setDestinations(String destinations) {
        this.destinations = destinations;
    }

    public String getVia() {
        return via;
    }

    public void setVia(String via) {
        this.via = via;
    }

    public String getLines() {
        return lines;
    }

    public void setLines(String lines) {
        this.lines = lines;
    }

    public String getProducts() {
        return products;
    }

    public void setProducts(String products) {
        this.products = products;
    }

    public String getPlatforms() {
        return platforms;
    }

    public void setPlatforms(String platforms) {
        this.platforms = platforms;
    }

    public int getWalkingMinutes() {
        return walkingMinutes;
    }

    public void setWalkingMinutes(int walkingMinutes) {
        this.walkingMinutes = walkingMinutes;
    }

    public int getMaxRows() {
        return maxRows;
    }

    public void setMaxRows(int maxRows) {
        this.maxRows = maxRows;
    }

    public int getLeadMinutes() {
        return leadMinutes;
    }

    public void setLeadMinutes(int leadMinutes) {
        this.leadMinutes = leadMinutes;
    }

    public int getRefreshMinutes() {
        return refreshMinutes;
    }

    public void setRefreshMinutes(int refreshMinutes) {
        this.refreshMinutes = refreshMinutes;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getCreatedMs() {
        return createdMs;
    }

    public long getUpdatedMs() {
        return updatedMs;
    }

    public void setUpdatedMs(long updatedMs) {
        this.updatedMs = updatedMs;
    }

    public int getVersion() {
        return version;
    }
}
