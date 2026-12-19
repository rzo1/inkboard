package dev.inkboard.core.settings;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

/** One row of the key/value settings table {@code core_setting}. */
@Entity
@Table(name = "core_setting")
public class SettingEntity {

    @Id
    @Column(name = "setting_key", length = 190)
    private String key;

    @Lob
    @Column(name = "setting_value")
    private String value;

    /** Epoch milliseconds of the last change. */
    @Column(name = "updated_ms", nullable = false)
    private long updatedMs;

    protected SettingEntity() {
    }

    public SettingEntity(String key) {
        this.key = key;
    }

    public String getKey() {
        return key;
    }

    public String getValue() {
        return value;
    }

    public void setValue(String value) {
        this.value = value;
    }

    public long getUpdatedMs() {
        return updatedMs;
    }

    public void setUpdatedMs(long updatedMs) {
        this.updatedMs = updatedMs;
    }
}
