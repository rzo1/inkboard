package dev.inkboard.photo.store;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/** Row of {@code photo_photo}; see {@link Photo} for the meaning. The image bytes are in {@code photo_data}. */
@Entity
@Table(name = "photo_photo")
public class PhotoEntity {

    @Id
    @Column(name = "id", length = 36)
    private String id;

    @Column(name = "caption", nullable = false, length = 300)
    private String caption;

    @Column(name = "taken_on")
    private LocalDate takenOn;

    @Column(name = "album", nullable = false, length = 60)
    private String album;

    @Column(name = "tags", nullable = false, length = 400)
    private String tags;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "focal_x", nullable = false)
    private double focalX;

    @Column(name = "focal_y", nullable = false)
    private double focalY;

    @Column(name = "width", nullable = false)
    private int width;

    @Column(name = "height", nullable = false)
    private int height;

    @Column(name = "master_bytes", nullable = false)
    private int masterBytes;

    /** Persons on the photo ({@code photo_person}, both foreign keys {@code ON DELETE CASCADE}). */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "photo_person", joinColumns = @JoinColumn(name = "photo_id"))
    @Column(name = "person_id", nullable = false)
    private Set<Long> persons = new HashSet<>();

    @Version
    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "created_ms", nullable = false)
    private long createdMs;

    @Column(name = "updated_ms", nullable = false)
    private long updatedMs;

    protected PhotoEntity() {
    }

    public PhotoEntity(String id, long createdMs) {
        this.id = id;
        this.createdMs = createdMs;
        this.updatedMs = createdMs;
    }

    public String getId() {
        return id;
    }

    public String getCaption() {
        return caption;
    }

    public void setCaption(String caption) {
        this.caption = caption;
    }

    public LocalDate getTakenOn() {
        return takenOn;
    }

    public void setTakenOn(LocalDate takenOn) {
        this.takenOn = takenOn;
    }

    public String getAlbum() {
        return album;
    }

    public void setAlbum(String album) {
        this.album = album;
    }

    public String getTags() {
        return tags;
    }

    public void setTags(String tags) {
        this.tags = tags;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public double getFocalX() {
        return focalX;
    }

    public void setFocalX(double focalX) {
        this.focalX = focalX;
    }

    public double getFocalY() {
        return focalY;
    }

    public void setFocalY(double focalY) {
        this.focalY = focalY;
    }

    public int getWidth() {
        return width;
    }

    public void setWidth(int width) {
        this.width = width;
    }

    public int getHeight() {
        return height;
    }

    public void setHeight(int height) {
        this.height = height;
    }

    public int getMasterBytes() {
        return masterBytes;
    }

    public void setMasterBytes(int masterBytes) {
        this.masterBytes = masterBytes;
    }

    public Set<Long> getPersons() {
        return persons;
    }

    /** Replaces the persons in place (only the difference is written). */
    public void setPersons(Collection<Long> ids) {
        persons.retainAll(ids);
        persons.addAll(ids);
    }

    public int getVersion() {
        return version;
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
