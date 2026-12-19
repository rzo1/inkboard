package dev.inkboard.core.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** The single admin account, row {@code id = 1} of {@code core_admin}. */
@Entity
@Table(name = "core_admin")
public class AdminEntity {

    public static final int ID = 1;

    @Id
    @Column(name = "id")
    private int id;

    @Column(name = "password_hash", nullable = false, length = 512)
    private String passwordHash;

    @Column(name = "must_change_password", nullable = false)
    private boolean mustChangePassword;

    @Column(name = "created_ms", nullable = false)
    private long createdMs;

    @Column(name = "password_changed_ms")
    private Long passwordChangedMs;

    protected AdminEntity() {
    }

    public AdminEntity(String passwordHash, boolean mustChangePassword, long createdMs) {
        this.id = ID;
        this.passwordHash = passwordHash;
        this.mustChangePassword = mustChangePassword;
        this.createdMs = createdMs;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public boolean isMustChangePassword() {
        return mustChangePassword;
    }

    public void setMustChangePassword(boolean mustChangePassword) {
        this.mustChangePassword = mustChangePassword;
    }

    public long getCreatedMs() {
        return createdMs;
    }

    public Long getPasswordChangedMs() {
        return passwordChangedMs;
    }

    public void setPasswordChangedMs(Long passwordChangedMs) {
        this.passwordChangedMs = passwordChangedMs;
    }
}
