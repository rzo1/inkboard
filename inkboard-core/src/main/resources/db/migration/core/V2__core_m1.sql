-- M1: admin account, targets (with footer settings and device telemetry), battery history, pages,
-- widget instances.
-- PostgreSQL (M6c); standard SQL except TEXT for long values. Points in time are stored as epoch milliseconds (BIGINT, UTC): portable and
-- mapped by JPA without any dialect-specific type. Ids are application-generated UUIDs.
-- The schema is owned by Flyway; OpenJPA never creates or alters tables.

ALTER TABLE core_setting ADD COLUMN updated_ms BIGINT DEFAULT 0 NOT NULL;
ALTER TABLE core_setting DROP COLUMN updated_at;

-- exactly one row (id = 1): the single admin user
CREATE TABLE core_admin (
    id                   INTEGER      NOT NULL,
    password_hash        VARCHAR(512) NOT NULL,
    must_change_password BOOLEAN      NOT NULL,
    created_ms           BIGINT       NOT NULL,
    password_changed_ms  BIGINT,
    CONSTRAINT pk_core_admin PRIMARY KEY (id),
    CONSTRAINT ck_core_admin_single CHECK (id = 1)
);

CREATE TABLE core_target (
    id               VARCHAR(36)  NOT NULL,
    name             VARCHAR(100) NOT NULL,
    width            INTEGER      NOT NULL,
    height           INTEGER      NOT NULL,
    rotation         INTEGER      NOT NULL,
    gray_levels      INTEGER      NOT NULL,
    locale           VARCHAR(35)  NOT NULL,
    timezone         VARCHAR(64)  NOT NULL,
    latitude         DOUBLE PRECISION,
    longitude        DOUBLE PRECISION,
    refresh_seconds  INTEGER      NOT NULL,
    -- "last updated" footer of the rendered images
    footer_enabled   BOOLEAN      DEFAULT TRUE NOT NULL,
    footer_corner    VARCHAR(20)  DEFAULT 'bottom-right' NOT NULL,
    footer_battery   BOOLEAN      DEFAULT FALSE NOT NULL,
    -- access token of the Kindle endpoint, AES-GCM encrypted with the key file of the data directory
    access_token_enc VARCHAR(512) NOT NULL,
    last_seen_ms     BIGINT,
    -- telemetry the device sent with its last image request (display only)
    last_battery     INTEGER,
    last_charging    BOOLEAN,
    last_wifi        INTEGER,
    last_firmware    VARCHAR(32),
    last_model       VARCHAR(32),
    last_uptime_s    BIGINT,
    last_script      INTEGER,
    last_temp_c      INTEGER,
    last_storage_mib BIGINT,
    last_mem_mib     BIGINT,
    -- the device follows the server's X-Inkboard-Schedule (sched=1)
    last_sched       BOOLEAN,
    -- result of the device's previous fetch (last=ok|size|png|http4xx|http5xx|net|timeout)
    last_result      VARCHAR(8),
    -- X-Inkboard-Schedule sent with the last image, and the device's next wake-up as computed at
    -- that fetch from the schedule it had before (the device evaluates its schedule before fetching)
    last_schedule    VARCHAR(1024),
    expected_wake_ms BIGINT,
    -- playlist cursor: the page shown last and its position in the playlist at that time
    cursor_page_id   VARCHAR(36),
    cursor_position  INTEGER      DEFAULT 0 NOT NULL,
    created_ms       BIGINT       NOT NULL,
    updated_ms       BIGINT       NOT NULL,
    CONSTRAINT pk_core_target PRIMARY KEY (id),
    CONSTRAINT ck_core_target_rotation CHECK (rotation IN (0, 90, 180, 270)),
    CONSTRAINT ck_core_target_gray CHECK (gray_levels BETWEEN 2 AND 256),
    CONSTRAINT ck_core_target_battery CHECK (last_battery IS NULL OR last_battery BETWEEN 0 AND 100),
    CONSTRAINT ck_core_target_wifi CHECK (last_wifi IS NULL OR last_wifi BETWEEN 0 AND 100),
    CONSTRAINT ck_core_target_corner CHECK (footer_corner IN ('top-left', 'top-right', 'bottom-left', 'bottom-right'))
);

-- battery history for the trend: at most one sample per target every 30 minutes, kept for 7 days
CREATE TABLE core_battery_sample (
    id         VARCHAR(36) NOT NULL,
    target_id  VARCHAR(36) NOT NULL,
    sampled_ms BIGINT      NOT NULL,
    level      INTEGER     NOT NULL,
    charging   BOOLEAN,
    CONSTRAINT pk_core_battery_sample PRIMARY KEY (id),
    CONSTRAINT fk_core_battery_sample_target FOREIGN KEY (target_id) REFERENCES core_target (id) ON DELETE CASCADE,
    CONSTRAINT ck_core_battery_sample_level CHECK (level BETWEEN 0 AND 100)
);
CREATE INDEX ix_core_battery_sample_target ON core_battery_sample (target_id, sampled_ms);

CREATE TABLE core_page (
    id           VARCHAR(36)  NOT NULL,
    target_id    VARCHAR(36)  NOT NULL,
    name         VARCHAR(100) NOT NULL,
    position     INTEGER      NOT NULL,
    enabled      BOOLEAN      DEFAULT TRUE NOT NULL,
    -- optimistic lock of the layout editor: incremented on every save of the widget list
    layout_version INTEGER    DEFAULT 0 NOT NULL,
    -- widget geometry per grid ("12x16" -> [{id,x,y,w,h}]) as JSON, so rotating a target back
    -- restores the layout it had in that grid (see LayoutMemory); NULL = nothing remembered
    layout_memory TEXT,
    created_ms   BIGINT       NOT NULL,
    updated_ms   BIGINT       NOT NULL,
    CONSTRAINT pk_core_page PRIMARY KEY (id),
    CONSTRAINT fk_core_page_target FOREIGN KEY (target_id) REFERENCES core_target (id) ON DELETE CASCADE
);

-- Time windows of a playlist entry (page); no row = always eligible. Evaluated in the target's local
-- wall time (see PageWindow): minutes of the day, start inclusive, end exclusive, end 1440 = 24:00,
-- end < start = overnight window; days (MON,TUE,...) refer to the local day the window starts on.
-- Edited from M7 on; M1 already evaluates them for the playlist.
CREATE TABLE core_page_window (
    id           VARCHAR(36)  NOT NULL,
    page_id      VARCHAR(36)  NOT NULL,
    position     INTEGER      NOT NULL,
    start_minute INTEGER      NOT NULL,
    end_minute   INTEGER      NOT NULL,
    days         VARCHAR(27)  NOT NULL,
    CONSTRAINT pk_core_page_window PRIMARY KEY (id),
    CONSTRAINT fk_core_page_window_page FOREIGN KEY (page_id) REFERENCES core_page (id) ON DELETE CASCADE,
    CONSTRAINT ck_core_page_window_start CHECK (start_minute BETWEEN 0 AND 1439),
    CONSTRAINT ck_core_page_window_end CHECK (end_minute BETWEEN 1 AND 1440 AND end_minute <> start_minute)
);
CREATE INDEX ix_core_page_window_page ON core_page_window (page_id, position);

CREATE INDEX ix_core_page_target ON core_page (target_id, position);

CREATE TABLE core_widget (
    id          VARCHAR(36)  NOT NULL,
    page_id     VARCHAR(36)  NOT NULL,
    widget_type VARCHAR(100) NOT NULL,
    grid_x      INTEGER      NOT NULL,
    grid_y      INTEGER      NOT NULL,
    grid_w      INTEGER      NOT NULL,
    grid_h      INTEGER      NOT NULL,
    -- configuration as a JSON object, described by the widget type's ConfigSchema
    config      TEXT NOT NULL,
    position    INTEGER      NOT NULL,
    CONSTRAINT pk_core_widget PRIMARY KEY (id),
    CONSTRAINT fk_core_widget_page FOREIGN KEY (page_id) REFERENCES core_page (id) ON DELETE CASCADE
);
CREATE INDEX ix_core_widget_page ON core_widget (page_id, position);

-- Readiness probe (DatabaseProbe): /health/ready inserts and deletes a row here in a transaction that
-- is rolled back, so the check really writes and evaluates a CHECK constraint. Always empty.
CREATE TABLE core_probe (
    id    INTEGER NOT NULL,
    probe_value INTEGER NOT NULL,
    CONSTRAINT pk_core_probe PRIMARY KEY (id),
    CONSTRAINT ck_core_probe_value CHECK (probe_value BETWEEN 0 AND 100)
);
