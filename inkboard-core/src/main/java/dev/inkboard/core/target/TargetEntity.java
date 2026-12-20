package dev.inkboard.core.target;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A device that fetches images: row of {@code core_target}. */
@Entity
@Table(name = "core_target")
public class TargetEntity {

    @Id
    @Column(name = "id", length = 36)
    private String id;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "width", nullable = false)
    private int width;

    @Column(name = "height", nullable = false)
    private int height;

    @Column(name = "rotation", nullable = false)
    private int rotation;

    @Column(name = "gray_levels", nullable = false)
    private int grayLevels;

    @Column(name = "locale", nullable = false, length = 35)
    private String locale;

    @Column(name = "timezone", nullable = false, length = 64)
    private String timezone;

    @Column(name = "latitude")
    private Double latitude;

    @Column(name = "longitude")
    private Double longitude;

    @Column(name = "refresh_seconds", nullable = false)
    private int refreshSeconds;

    /** Night quiet hours (minutes of the day, local wall time); both {@code null}: none. See {@link QuietHours}. */
    @Column(name = "quiet_start_min")
    private Integer quietStartMinute;

    @Column(name = "quiet_end_min")
    private Integer quietEndMinute;

    @Column(name = "access_token_enc", nullable = false, length = 512)
    private String accessTokenEncrypted;

    @Column(name = "last_seen_ms")
    private Long lastSeenMs;

    @Column(name = "last_battery")
    private Integer lastBattery;

    @Column(name = "footer_enabled", nullable = false)
    private boolean footerEnabled;

    @Column(name = "footer_corner", nullable = false, length = 20)
    private String footerCorner;

    @Column(name = "footer_battery", nullable = false)
    private boolean footerBattery;

    @Column(name = "last_charging")
    private Boolean lastCharging;

    @Column(name = "last_wifi")
    private Integer lastWifi;

    @Column(name = "last_firmware", length = 32)
    private String lastFirmware;

    @Column(name = "last_model", length = 32)
    private String lastModel;

    @Column(name = "last_uptime_s")
    private Long lastUptimeSeconds;

    @Column(name = "last_script")
    private Integer lastScript;

    @Column(name = "last_temp_c")
    private Integer lastTemperature;

    @Column(name = "last_storage_mib")
    private Long lastStorageMiB;

    @Column(name = "last_mem_mib")
    private Long lastMemoryMiB;

    /** Whether the device said it follows the server's schedule ({@code sched=1}). */
    @Column(name = "last_sched")
    private Boolean lastScheduled;

    /** {@code last}: result of the device's previous fetch. */
    @Column(name = "last_result", length = 8)
    private String lastResult;

    /** {@code X-Inkboard-Schedule} sent with the last image. */
    @Column(name = "last_schedule", length = 1024)
    private String lastSchedule;

    /** The device's expected next wake-up after the last fetch (epoch ms), see {@code TargetService.recordVisit}. */
    @Column(name = "expected_wake_ms")
    private Long expectedWakeMs;

    @Column(name = "cursor_page_id", length = 36)
    private String cursorPageId;

    @Column(name = "cursor_position", nullable = false)
    private int cursorPosition;

    /** Optimistic lock of the playlist editor; changed only by bulk updates of {@link TargetService}. */
    @Column(name = "playlist_version", nullable = false)
    private int playlistVersion;

    /** Optimistic lock of the device settings; incremented by {@link TargetService#updateTarget}. */
    @Column(name = "settings_version", nullable = false)
    private int settingsVersion;

    @Column(name = "created_ms", nullable = false)
    private long createdMs;

    @Column(name = "updated_ms", nullable = false)
    private long updatedMs;

    protected TargetEntity() {
    }

    public TargetEntity(String id, long createdMs) {
        this.id = id;
        this.createdMs = createdMs;
        this.updatedMs = createdMs;
        this.footerEnabled = true;
        this.footerCorner = "bottom-right";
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

    public int getRotation() {
        return rotation;
    }

    public void setRotation(int rotation) {
        this.rotation = rotation;
    }

    public int getGrayLevels() {
        return grayLevels;
    }

    public void setGrayLevels(int grayLevels) {
        this.grayLevels = grayLevels;
    }

    public String getLocale() {
        return locale;
    }

    public void setLocale(String locale) {
        this.locale = locale;
    }

    public String getTimezone() {
        return timezone;
    }

    public void setTimezone(String timezone) {
        this.timezone = timezone;
    }

    public Double getLatitude() {
        return latitude;
    }

    public void setLatitude(Double latitude) {
        this.latitude = latitude;
    }

    public Double getLongitude() {
        return longitude;
    }

    public void setLongitude(Double longitude) {
        this.longitude = longitude;
    }

    public int getRefreshSeconds() {
        return refreshSeconds;
    }

    public void setRefreshSeconds(int refreshSeconds) {
        this.refreshSeconds = refreshSeconds;
    }

    /** The quiet hours, or {@code null} if the target has none (or the stored pair is not valid). */
    public QuietHours getQuietHours() {
        if (quietStartMinute == null || quietEndMinute == null) {
            return null;
        }
        try {
            return new QuietHours(quietStartMinute, quietEndMinute);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public void setQuietHours(QuietHours quiet) {
        this.quietStartMinute = quiet == null ? null : quiet.startMinute();
        this.quietEndMinute = quiet == null ? null : quiet.endMinute();
    }

    public String getAccessTokenEncrypted() {
        return accessTokenEncrypted;
    }

    public void setAccessTokenEncrypted(String accessTokenEncrypted) {
        this.accessTokenEncrypted = accessTokenEncrypted;
    }

    public Long getLastSeenMs() {
        return lastSeenMs;
    }

    public void setLastSeenMs(Long lastSeenMs) {
        this.lastSeenMs = lastSeenMs;
    }

    public Integer getLastBattery() {
        return lastBattery;
    }

    public void setLastBattery(Integer lastBattery) {
        this.lastBattery = lastBattery;
    }

    public String getCursorPageId() {
        return cursorPageId;
    }

    public void setCursorPageId(String cursorPageId) {
        this.cursorPageId = cursorPageId;
    }

    public int getCursorPosition() {
        return cursorPosition;
    }

    public void setCursorPosition(int cursorPosition) {
        this.cursorPosition = cursorPosition;
    }

    public int getSettingsVersion() {
        return settingsVersion;
    }

    public void setSettingsVersion(int settingsVersion) {
        this.settingsVersion = settingsVersion;
    }

    public int getPlaylistVersion() {
        return playlistVersion;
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

    public boolean isFooterEnabled() {
        return footerEnabled;
    }

    public void setFooterEnabled(boolean footerEnabled) {
        this.footerEnabled = footerEnabled;
    }

    public String getFooterCorner() {
        return footerCorner;
    }

    public void setFooterCorner(String footerCorner) {
        this.footerCorner = footerCorner;
    }

    public boolean isFooterBattery() {
        return footerBattery;
    }

    public void setFooterBattery(boolean footerBattery) {
        this.footerBattery = footerBattery;
    }

    public Boolean getLastCharging() {
        return lastCharging;
    }

    public void setLastCharging(Boolean lastCharging) {
        this.lastCharging = lastCharging;
    }

    public Integer getLastWifi() {
        return lastWifi;
    }

    public void setLastWifi(Integer lastWifi) {
        this.lastWifi = lastWifi;
    }

    public String getLastFirmware() {
        return lastFirmware;
    }

    public void setLastFirmware(String lastFirmware) {
        this.lastFirmware = lastFirmware;
    }

    public String getLastModel() {
        return lastModel;
    }

    public void setLastModel(String lastModel) {
        this.lastModel = lastModel;
    }

    public Long getLastUptimeSeconds() {
        return lastUptimeSeconds;
    }

    public void setLastUptimeSeconds(Long lastUptimeSeconds) {
        this.lastUptimeSeconds = lastUptimeSeconds;
    }

    public Integer getLastScript() {
        return lastScript;
    }

    public void setLastScript(Integer lastScript) {
        this.lastScript = lastScript;
    }

    public Integer getLastTemperature() {
        return lastTemperature;
    }

    public void setLastTemperature(Integer lastTemperature) {
        this.lastTemperature = lastTemperature;
    }

    public Long getLastStorageMiB() {
        return lastStorageMiB;
    }

    public void setLastStorageMiB(Long lastStorageMiB) {
        this.lastStorageMiB = lastStorageMiB;
    }

    public Long getLastMemoryMiB() {
        return lastMemoryMiB;
    }

    public void setLastMemoryMiB(Long lastMemoryMiB) {
        this.lastMemoryMiB = lastMemoryMiB;
    }

    public Boolean getLastScheduled() {
        return lastScheduled;
    }

    public void setLastScheduled(Boolean lastScheduled) {
        this.lastScheduled = lastScheduled;
    }

    public String getLastResult() {
        return lastResult;
    }

    public void setLastResult(String lastResult) {
        this.lastResult = lastResult;
    }

    public String getLastSchedule() {
        return lastSchedule;
    }

    public void setLastSchedule(String lastSchedule) {
        this.lastSchedule = lastSchedule;
    }

    public Long getExpectedWakeMs() {
        return expectedWakeMs;
    }

    public void setExpectedWakeMs(Long expectedWakeMs) {
        this.expectedWakeMs = expectedWakeMs;
    }
}
