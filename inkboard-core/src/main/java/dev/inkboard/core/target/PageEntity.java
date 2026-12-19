package dev.inkboard.core.target;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A page of a target's playlist: row of {@code core_page}. Its time windows are rows of
 * {@code core_page_window} ({@link PageWindowEntity}).
 */
@Entity
@Table(name = "core_page")
public class PageEntity {

    @Id
    @Column(name = "id", length = 36)
    private String id;

    @Column(name = "target_id", nullable = false, length = 36)
    private String targetId;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "position", nullable = false)
    private int position;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    /** Optimistic lock of the layout editor, incremented on every save of the widget list. */
    @Column(name = "layout_version", nullable = false)
    private int layoutVersion;

    /** Widget geometry per grid, JSON ({@link LayoutMemory}); {@code null} = nothing remembered. */
    @jakarta.persistence.Lob
    @Column(name = "layout_memory")
    private String layoutMemory;

    @Column(name = "layout_grid")
    private String layoutGrid;

    /** First local date (target's zone) the page may be shown on; {@code null} = no lower bound. */
    @Column(name = "valid_from")
    private java.time.LocalDate validFrom;

    /** Last local date (inclusive) the page may be shown on; {@code null} = no upper bound. */
    @Column(name = "valid_until")
    private java.time.LocalDate validUntil;

    /** While this page is eligible, only eligible exclusive pages rotate. */
    @Column(name = "exclusive_page", nullable = false)
    private boolean exclusive;

    @Column(name = "created_ms", nullable = false)
    private long createdMs;

    @Column(name = "updated_ms", nullable = false)
    private long updatedMs;

    protected PageEntity() {
    }

    public PageEntity(String id, String targetId, long createdMs) {
        this.id = id;
        this.targetId = targetId;
        this.createdMs = createdMs;
        this.updatedMs = createdMs;
        this.enabled = true;
    }

    public String getId() {
        return id;
    }

    public String getTargetId() {
        return targetId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public int getPosition() {
        return position;
    }

    public void setPosition(int position) {
        this.position = position;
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

    public int getLayoutVersion() {
        return layoutVersion;
    }

    public String getLayoutMemory() {
        return layoutMemory;
    }

    public void setLayoutMemory(String layoutMemory) {
        this.layoutMemory = layoutMemory;
    }

    /** The cell grid ({@code "12x16"}) the current layout version was made on; {@code null} if unknown. */
    public String getLayoutGrid() {
        return layoutGrid;
    }

    public void setLayoutGrid(String layoutGrid) {
        this.layoutGrid = layoutGrid;
    }

    public java.time.LocalDate getValidFrom() {
        return validFrom;
    }

    public java.time.LocalDate getValidUntil() {
        return validUntil;
    }

    public boolean isExclusive() {
        return exclusive;
    }

    /** Date range and exclusive flag of the playlist entry; returns whether anything changed. */
    public boolean setPlaylistRules(java.time.LocalDate validFrom, java.time.LocalDate validUntil, boolean exclusive) {
        boolean changed = !java.util.Objects.equals(this.validFrom, validFrom)
                || !java.util.Objects.equals(this.validUntil, validUntil) || this.exclusive != exclusive;
        this.validFrom = validFrom;
        this.validUntil = validUntil;
        this.exclusive = exclusive;
        return changed;
    }
}
