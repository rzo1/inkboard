-- Photo of the day: uploaded photos, normalized on the server. PostgreSQL; standard SQL except BYTEA for the image
-- bytes. Ids are application-generated UUIDs, points in time epoch milliseconds (UTC), as in the other modules.
-- The schema is owned by Flyway; OpenJPA never creates or alters tables.
--
-- Storage decision (docs/DECISIONS.md): the normalized master and the thumbnail live in the database (photo_data),
-- not in the data directory, so the admin "Download backup" (a logical dump of all tables) and its restore cover
-- them without any extra step, and deleting a photo removes its bytes in the same transaction (FK cascade).
-- The uploaded original is never stored.

CREATE TABLE photo_photo (
    id            VARCHAR(36)   NOT NULL,
    caption       VARCHAR(300)  DEFAULT '' NOT NULL,
    -- the day the picture was taken (EXIF DateTimeOriginal if present, editable), local date
    taken_on      DATE,
    -- album name, '' for none
    album         VARCHAR(60)   DEFAULT '' NOT NULL,
    -- normalized tags, comma separated, '' for none
    tags          VARCHAR(400)  DEFAULT '' NOT NULL,
    enabled       BOOLEAN       NOT NULL,
    -- focal point of the crop ("fill"), relative to the master: 0..1 from the left / top
    focal_x       DOUBLE PRECISION DEFAULT 0.5 NOT NULL,
    focal_y       DOUBLE PRECISION DEFAULT 0.5 NOT NULL,
    -- size of the stored master in pixels (upright, EXIF orientation applied)
    width         INTEGER       NOT NULL,
    height        INTEGER       NOT NULL,
    -- size of the stored master in bytes (JPEG)
    master_bytes  INTEGER       NOT NULL,
    version       INTEGER       NOT NULL,
    created_ms    BIGINT        NOT NULL,
    updated_ms    BIGINT        NOT NULL,
    CONSTRAINT pk_photo_photo PRIMARY KEY (id),
    CONSTRAINT ck_photo_focal CHECK (focal_x >= 0 AND focal_x <= 1 AND focal_y >= 0 AND focal_y <= 1),
    CONSTRAINT ck_photo_size CHECK (width > 0 AND height > 0 AND master_bytes > 0)
);

CREATE INDEX ix_photo_photo_enabled ON photo_photo (enabled);

-- The image bytes, one row per photo, deleted with it.
CREATE TABLE photo_data (
    photo_id  VARCHAR(36) NOT NULL,
    -- normalized master: sRGB JPEG, long edge at most 2400 px, no metadata
    master    BYTEA       NOT NULL,
    -- small JPEG for the web app's list and focal point picker (long edge 480 px), no metadata
    thumb     BYTEA       NOT NULL,
    CONSTRAINT pk_photo_data PRIMARY KEY (photo_id),
    CONSTRAINT fk_photo_data_photo FOREIGN KEY (photo_id) REFERENCES photo_photo (id) ON DELETE CASCADE
);

-- Persons shown on a photo (person markers in the caption band). No rows = nobody in particular.
-- Both foreign keys cascade: deleting a photo removes its rows; deleting a person removes it from every photo and the
-- photo stays (the module's PersonDeletionHook does the same explicitly inside the deleting transaction).
CREATE TABLE photo_person (
    photo_id   VARCHAR(36) NOT NULL,
    person_id  BIGINT      NOT NULL,
    CONSTRAINT pk_photo_person PRIMARY KEY (photo_id, person_id),
    CONSTRAINT fk_photo_person_photo FOREIGN KEY (photo_id) REFERENCES photo_photo (id) ON DELETE CASCADE,
    CONSTRAINT fk_photo_person_person FOREIGN KEY (person_id) REFERENCES core_person (id) ON DELETE CASCADE
);

CREATE INDEX ix_photo_person_person ON photo_person (person_id);
