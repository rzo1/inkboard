package dev.inkboard.waste.config;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Display settings of one waste type: row of {@code waste_type_setting} (one per type, seeded by Flyway). */
@Entity
@Table(name = "waste_type_setting")
public class TypeSettingEntity {

    @Id
    @Column(name = "type_id", length = 16)
    private String typeId;

    @Column(name = "hidden", nullable = false)
    private boolean hidden;

    @Column(name = "label", length = 40)
    private String label;

    protected TypeSettingEntity() {
        // JPA
    }

    public TypeSettingEntity(String typeId) {
        this.typeId = typeId;
    }

    public String getTypeId() {
        return typeId;
    }

    public boolean isHidden() {
        return hidden;
    }

    public void setHidden(boolean hidden) {
        this.hidden = hidden;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }
}
