package dev.inkboard.wifi.store;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** One Wi-Fi network: row of {@code wifi_network}. The password is stored encrypted ({@code SecretCipher}). */
@Entity
@Table(name = "wifi_network")
public class WifiNetworkEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "ssid", nullable = false, length = 32)
    private String ssid;

    @Column(name = "security", nullable = false, length = 8)
    private String security;

    @Column(name = "password_enc", length = 2048)
    private String passwordEncrypted;

    @Column(name = "hidden", nullable = false)
    private boolean hidden;

    /** Optimistic version: the API's {@code version}, incremented by every update. */
    @Version
    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "created_ms", nullable = false)
    private long createdMs;

    @Column(name = "updated_ms", nullable = false)
    private long updatedMs;

    protected WifiNetworkEntity() {
        // JPA
    }

    public WifiNetworkEntity(long createdMs) {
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

    public String getSsid() {
        return ssid;
    }

    public void setSsid(String ssid) {
        this.ssid = ssid;
    }

    public String getSecurity() {
        return security;
    }

    public void setSecurity(String security) {
        this.security = security;
    }

    public String getPasswordEncrypted() {
        return passwordEncrypted;
    }

    public void setPasswordEncrypted(String passwordEncrypted) {
        this.passwordEncrypted = passwordEncrypted;
    }

    public boolean isHidden() {
        return hidden;
    }

    public void setHidden(boolean hidden) {
        this.hidden = hidden;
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
