package dev.inkboard.messages.store;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/** Row of {@code messages_message}; see {@link Message} for the meaning. */
@Entity
@Table(name = "messages_message")
public class MessageEntity {

    @Id
    @Column(name = "id", length = 36)
    private String id;

    @Column(name = "title", nullable = false, length = 100)
    private String title;

    /** JSON of the rich-text document. */
    @Lob
    @Column(name = "content", nullable = false)
    private String content;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "tags", nullable = false, length = 400)
    private String tags;

    @Column(name = "date_from")
    private LocalDate dateFrom;

    @Column(name = "date_until")
    private LocalDate dateUntil;

    @Column(name = "days", nullable = false, length = 27)
    private String days;

    @Column(name = "start_minute")
    private Integer startMinute;

    @Column(name = "end_minute")
    private Integer endMinute;

    /**
     * Ids of the addressee persons ({@code messages_addressee}, both foreign keys {@code ON DELETE CASCADE}).
     * Loaded with the message: the widget reads them at every render.
     */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "messages_addressee", joinColumns = @JoinColumn(name = "message_id"))
    @Column(name = "person_id", nullable = false)
    private Set<Long> addressees = new HashSet<>();

    @Version
    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "created_ms", nullable = false)
    private long createdMs;

    @Column(name = "updated_ms", nullable = false)
    private long updatedMs;

    protected MessageEntity() {
    }

    public MessageEntity(String id, long createdMs) {
        this.id = id;
        this.createdMs = createdMs;
        this.updatedMs = createdMs;
    }

    public String getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getTags() {
        return tags;
    }

    public void setTags(String tags) {
        this.tags = tags;
    }

    public LocalDate getDateFrom() {
        return dateFrom;
    }

    public void setDateFrom(LocalDate dateFrom) {
        this.dateFrom = dateFrom;
    }

    public LocalDate getDateUntil() {
        return dateUntil;
    }

    public void setDateUntil(LocalDate dateUntil) {
        this.dateUntil = dateUntil;
    }

    public String getDays() {
        return days;
    }

    public void setDays(String days) {
        this.days = days;
    }

    public Integer getStartMinute() {
        return startMinute;
    }

    public void setStartMinute(Integer startMinute) {
        this.startMinute = startMinute;
    }

    public Integer getEndMinute() {
        return endMinute;
    }

    public void setEndMinute(Integer endMinute) {
        this.endMinute = endMinute;
    }

    public Set<Long> getAddressees() {
        return addressees;
    }

    /** Replaces the addressees in place (only the difference is written). */
    public void setAddressees(Collection<Long> ids) {
        addressees.retainAll(ids);
        addressees.addAll(ids);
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
