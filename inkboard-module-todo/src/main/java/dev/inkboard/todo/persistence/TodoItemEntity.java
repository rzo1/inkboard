package dev.inkboard.todo.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.LocalDate;

/**
 * Row of {@code todo_item}. {@link #rowVersion} is the JPA optimistic lock of every write; the content
 * version clients see ({@link #version}) is an ordinary column maintained by the domain service.
 */
@Entity
@Table(name = "todo_item")
public class TodoItemEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "person_id")
    private Long personId;

    @Column(name = "title", nullable = false, length = 400)
    private String title;

    @Column(name = "notes", length = 4000)
    private String notes;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "due_minute")
    private Integer dueMinute;

    @Column(name = "priority", nullable = false, length = 6)
    private String priority;

    @Column(name = "done", nullable = false)
    private boolean done;

    @Column(name = "done_ms")
    private Long doneMs;

    @Column(name = "sort_position", nullable = false)
    private long position;

    @Column(name = "created_ms", nullable = false)
    private long createdMs;

    @Column(name = "updated_ms", nullable = false)
    private long updatedMs;

    @Column(name = "version", nullable = false)
    private long version;

    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    protected TodoItemEntity() {
        // JPA
    }

    public TodoItemEntity(long createdMs) {
        this.createdMs = createdMs;
        this.updatedMs = createdMs;
    }

    public Long getId() {
        return id;
    }

    public Long getPersonId() {
        return personId;
    }

    public void setPersonId(Long personId) {
        this.personId = personId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public void setDueDate(LocalDate dueDate) {
        this.dueDate = dueDate;
    }

    public Integer getDueMinute() {
        return dueMinute;
    }

    public void setDueMinute(Integer dueMinute) {
        this.dueMinute = dueMinute;
    }

    public String getPriority() {
        return priority;
    }

    public void setPriority(String priority) {
        this.priority = priority;
    }

    public boolean isDone() {
        return done;
    }

    public void setDone(boolean done) {
        this.done = done;
    }

    public Long getDoneMs() {
        return doneMs;
    }

    public void setDoneMs(Long doneMs) {
        this.doneMs = doneMs;
    }

    public long getPosition() {
        return position;
    }

    public void setPosition(long position) {
        this.position = position;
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

    public long getVersion() {
        return version;
    }

    public void setVersion(long version) {
        this.version = version;
    }

    public long getRowVersion() {
        return rowVersion;
    }
}
