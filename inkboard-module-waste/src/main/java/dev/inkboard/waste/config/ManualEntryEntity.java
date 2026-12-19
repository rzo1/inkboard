package dev.inkboard.waste.config;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;

/** A pickup entered by hand: row of {@code waste_manual_entry}. */
@Entity
@Table(name = "waste_manual_entry")
public class ManualEntryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "pickup_date", nullable = false)
    private LocalDate pickupDate;

    @Column(name = "type_id", nullable = false, length = 16)
    private String typeId;

    @Column(name = "note", length = 100)
    private String note;

    @Column(name = "created_ms", nullable = false)
    private long createdMs;

    protected ManualEntryEntity() {
        // JPA
    }

    public ManualEntryEntity(long createdMs) {
        this.createdMs = createdMs;
    }

    public Long getId() {
        return id;
    }

    public LocalDate getPickupDate() {
        return pickupDate;
    }

    public void setPickupDate(LocalDate pickupDate) {
        this.pickupDate = pickupDate;
    }

    public String getTypeId() {
        return typeId;
    }

    public void setTypeId(String typeId) {
        this.typeId = typeId;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public long getCreatedMs() {
        return createdMs;
    }
}
