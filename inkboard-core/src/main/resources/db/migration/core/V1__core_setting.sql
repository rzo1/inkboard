-- Key/value store for functional configuration that is edited in the web UI.
-- PostgreSQL (M6c); standard SQL except TEXT for long values.
CREATE TABLE core_setting (
    setting_key   VARCHAR(190)             NOT NULL,
    setting_value TEXT,
    updated_at    TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_core_setting PRIMARY KEY (setting_key)
);
