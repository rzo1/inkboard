package dev.inkboard.core.target;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One point of a target's battery history: row of {@code core_battery_sample}. Written at most
 * every {@link TelemetryPolicy#SAMPLE_INTERVAL} per target and kept for
 * {@link TelemetryPolicy#HISTORY}.
 */
@Entity
@Table(name = "core_battery_sample")
public class BatterySampleEntity {

    @Id
    @Column(name = "id", length = 36)
    private String id;

    @Column(name = "target_id", nullable = false, length = 36)
    private String targetId;

    @Column(name = "sampled_ms", nullable = false)
    private long sampledMs;

    @Column(name = "level", nullable = false)
    private int level;

    @Column(name = "charging")
    private Boolean charging;

    protected BatterySampleEntity() {
    }

    public BatterySampleEntity(String id, String targetId, long sampledMs, int level, Boolean charging) {
        this.id = id;
        this.targetId = targetId;
        this.sampledMs = sampledMs;
        this.level = level;
        this.charging = charging;
    }

    public String getId() {
        return id;
    }

    public String getTargetId() {
        return targetId;
    }

    public long getSampledMs() {
        return sampledMs;
    }

    public int getLevel() {
        return level;
    }

    public Boolean getCharging() {
        return charging;
    }
}
