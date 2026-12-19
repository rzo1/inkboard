package dev.inkboard.core.target;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

/** A widget instance on a page: row of {@code core_widget}. */
@Entity
@Table(name = "core_widget")
public class WidgetEntity {

    @Id
    @Column(name = "id", length = 36)
    private String id;

    @Column(name = "page_id", nullable = false, length = 36)
    private String pageId;

    @Column(name = "widget_type", nullable = false, length = 100)
    private String type;

    @Column(name = "grid_x", nullable = false)
    private int x;

    @Column(name = "grid_y", nullable = false)
    private int y;

    @Column(name = "grid_w", nullable = false)
    private int w;

    @Column(name = "grid_h", nullable = false)
    private int h;

    /** JSON object. */
    @Lob
    @Column(name = "config", nullable = false)
    private String config;

    @Column(name = "position", nullable = false)
    private int position;

    protected WidgetEntity() {
    }

    public WidgetEntity(String id, String pageId) {
        this.id = id;
        this.pageId = pageId;
    }

    public String getId() {
        return id;
    }

    public String getPageId() {
        return pageId;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public int getX() {
        return x;
    }

    public void setX(int x) {
        this.x = x;
    }

    public int getY() {
        return y;
    }

    public void setY(int y) {
        this.y = y;
    }

    public int getW() {
        return w;
    }

    public void setW(int w) {
        this.w = w;
    }

    public int getH() {
        return h;
    }

    public void setH(int h) {
        this.h = h;
    }

    public String getConfig() {
        return config;
    }

    public void setConfig(String config) {
        this.config = config;
    }

    public int getPosition() {
        return position;
    }

    public void setPosition(int position) {
        this.position = position;
    }
}
