-- Photo of the day: the state of each rotation (docs/DECISIONS.md, "photo rotation keeps its round"). One row per
-- widget selection and target: which photos of the current round were shown, and the photo of the current step
-- (epoch day or device-fetch counter). Rows not used for 90 days are deleted by the application.

CREATE TABLE photo_rotation (
    -- SHA-256 (hex) of mode, target id and selection (album, tags, persons)
    rotation_key  VARCHAR(64)  NOT NULL,
    step          BIGINT       NOT NULL,
    current_id    VARCHAR(36)  NOT NULL,
    round         BIGINT       NOT NULL,
    -- ids shown in this round, comma separated, in order (includes current_id)
    shown         TEXT         NOT NULL,
    updated_ms    BIGINT       NOT NULL,
    CONSTRAINT pk_photo_rotation PRIMARY KEY (rotation_key)
);

CREATE INDEX ix_photo_rotation_updated ON photo_rotation (updated_ms);
