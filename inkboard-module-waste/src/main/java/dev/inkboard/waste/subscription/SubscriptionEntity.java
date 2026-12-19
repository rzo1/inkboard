package dev.inkboard.waste.subscription;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Configuration of one waste calendar subscription: row of {@code waste_subscription}. */
@Entity
@Table(name = "waste_subscription")
public class SubscriptionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "url_enc", nullable = false, length = 4096)
    private String urlEncrypted;

    @Column(name = "username", length = 200)
    private String username;

    @Column(name = "password_enc", length = 2048)
    private String passwordEncrypted;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "refresh_hours", nullable = false)
    private int refreshHours;

    @Column(name = "fetch_revision", nullable = false)
    private int fetchRevision;

    @Column(name = "created_ms", nullable = false)
    private long createdMs;

    @Column(name = "updated_ms", nullable = false)
    private long updatedMs;

    protected SubscriptionEntity() {
        // JPA
    }

    public SubscriptionEntity(long createdMs) {
        this.createdMs = createdMs;
        this.updatedMs = createdMs;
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

    public String getUrlEncrypted() {
        return urlEncrypted;
    }

    public void setUrlEncrypted(String urlEncrypted) {
        this.urlEncrypted = urlEncrypted;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPasswordEncrypted() {
        return passwordEncrypted;
    }

    public void setPasswordEncrypted(String passwordEncrypted) {
        this.passwordEncrypted = passwordEncrypted;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getRefreshHours() {
        return refreshHours;
    }

    public void setRefreshHours(int refreshHours) {
        this.refreshHours = refreshHours;
    }

    public int getFetchRevision() {
        return fetchRevision;
    }

    public void setFetchRevision(int fetchRevision) {
        this.fetchRevision = fetchRevision;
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
