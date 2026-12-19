package dev.inkboard.transit.config;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One configured departure provider: row of {@code transit_provider}. Credentials are stored encrypted. */
@Entity
@Table(name = "transit_provider")
public class ProviderEntity {

    @Id
    @Column(name = "id", length = 32)
    private String id;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "kind", nullable = false, length = 16)
    private String kind;

    @Column(name = "base_url", nullable = false, length = 500)
    private String baseUrl;

    @Column(name = "api_key_header", length = 64)
    private String apiKeyHeader;

    @Column(name = "api_key_enc", length = 2048)
    private String apiKeyEncrypted;

    @Column(name = "client_id_enc", length = 2048)
    private String clientIdEncrypted;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "created_ms", nullable = false)
    private long createdMs;

    @Column(name = "updated_ms", nullable = false)
    private long updatedMs;

    protected ProviderEntity() {
        // JPA
    }

    public ProviderEntity(String id, long createdMs) {
        this.id = id;
        this.createdMs = createdMs;
        this.updatedMs = createdMs;
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getKind() {
        return kind;
    }

    public void setKind(String kind) {
        this.kind = kind;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getApiKeyHeader() {
        return apiKeyHeader;
    }

    public void setApiKeyHeader(String apiKeyHeader) {
        this.apiKeyHeader = apiKeyHeader;
    }

    public String getApiKeyEncrypted() {
        return apiKeyEncrypted;
    }

    public void setApiKeyEncrypted(String apiKeyEncrypted) {
        this.apiKeyEncrypted = apiKeyEncrypted;
    }

    public String getClientIdEncrypted() {
        return clientIdEncrypted;
    }

    public void setClientIdEncrypted(String clientIdEncrypted) {
        this.clientIdEncrypted = clientIdEncrypted;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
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
