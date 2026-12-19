package dev.inkboard.core.target;

import dev.inkboard.core.kindle.PageWindow;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A time window of a playlist entry: row of {@code core_page_window}, see {@link PageWindow}. */
@Entity
@Table(name = "core_page_window")
public class PageWindowEntity {

    @Id
    @Column(name = "id", length = 36)
    private String id;

    @Column(name = "page_id", nullable = false, length = 36)
    private String pageId;

    @Column(name = "position", nullable = false)
    private int position;

    @Column(name = "start_minute", nullable = false)
    private int startMinute;

    @Column(name = "end_minute", nullable = false)
    private int endMinute;

    /** {@code MON,TUE,...}. */
    @Column(name = "days", nullable = false, length = 27)
    private String days;

    /** Refresh interval in minutes while the window is active and its page eligible; {@code null} = none. */
    @Column(name = "refresh_minutes")
    private Integer refreshMinutes;

    protected PageWindowEntity() {
    }

    public PageWindowEntity(String id, String pageId, int position, PageWindow window) {
        this.id = id;
        this.pageId = pageId;
        this.position = position;
        this.startMinute = window.startMinute();
        this.endMinute = window.endMinute();
        this.days = PageWindow.formatDays(window.days());
        this.refreshMinutes = window.refreshMinutes();
    }

    public String getPageId() {
        return pageId;
    }

    public int getPosition() {
        return position;
    }

    public PageWindow toWindow() {
        return new PageWindow(startMinute, endMinute, PageWindow.parseDays(days), refreshMinutes);
    }
}
