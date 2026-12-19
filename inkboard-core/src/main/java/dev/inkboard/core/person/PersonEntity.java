package dev.inkboard.core.person;

import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonMarker;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A member of the household: row of {@code core_person}. */
@Entity
@Table(name = "core_person")
public class PersonEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "short_label", nullable = false, length = 12)
    private String shortLabel;

    @Column(name = "marker_tone", nullable = false)
    private int markerTone;

    @Column(name = "marker_style", nullable = false, length = 10)
    private String markerStyle;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "created_ms", nullable = false)
    private long createdMs;

    @Column(name = "updated_ms", nullable = false)
    private long updatedMs;

    protected PersonEntity() {
        // JPA
    }

    public PersonEntity(long createdMs) {
        this.createdMs = createdMs;
        this.updatedMs = createdMs;
    }

    /** The SPI view of this row. */
    public Person toPerson() {
        PersonMarker.Style style = PersonMarker.Style.parse(markerStyle).orElse(PersonMarker.Style.SOLID);
        int tone = Math.max(0, Math.min(PersonMarker.TONES - 1, markerTone));
        return new Person(id, name, shortLabel, new PersonMarker(tone, style), sortOrder, active);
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

    public String getShortLabel() {
        return shortLabel;
    }

    public void setShortLabel(String shortLabel) {
        this.shortLabel = shortLabel;
    }

    public int getMarkerTone() {
        return markerTone;
    }

    public void setMarkerTone(int markerTone) {
        this.markerTone = markerTone;
    }

    public String getMarkerStyle() {
        return markerStyle;
    }

    public void setMarkerStyle(String markerStyle) {
        this.markerStyle = markerStyle;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(int sortOrder) {
        this.sortOrder = sortOrder;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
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
}
