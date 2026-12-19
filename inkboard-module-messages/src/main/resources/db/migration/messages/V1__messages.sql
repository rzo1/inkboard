-- M6b: owner-written messages (welcome text, message of the day, greetings).
-- PostgreSQL (M6c); standard SQL except TEXT for long values. Ids are application-generated UUIDs, points in time epoch milliseconds (UTC), as in the core.
-- The schema is owned by Flyway; OpenJPA never creates or alters tables.
-- Addressee persons (M2) follow in a later migration as a join table messages_addressee(message_id, person_id).

CREATE TABLE messages_message (
    id            VARCHAR(36)  NOT NULL,
    title         VARCHAR(100) NOT NULL,
    -- the rich-text document as JSON (paragraphs of styled runs, see RichDocument), never HTML
    content       TEXT         NOT NULL,
    enabled       BOOLEAN      NOT NULL,
    -- normalized tags, comma separated ("geburtstag,morgen"), empty for none
    tags          VARCHAR(400) DEFAULT '' NOT NULL,
    -- schedule, evaluated in the target's local wall time; all optional
    date_from     DATE,
    date_until    DATE,
    -- MON,TUE,... ; empty for every day
    days          VARCHAR(27)  DEFAULT '' NOT NULL,
    start_minute  INTEGER,
    end_minute    INTEGER,
    version       INTEGER      NOT NULL,
    created_ms    BIGINT       NOT NULL,
    updated_ms    BIGINT       NOT NULL,
    CONSTRAINT pk_messages_message PRIMARY KEY (id),
    CONSTRAINT ck_messages_window CHECK ((start_minute IS NULL AND end_minute IS NULL)
        OR (start_minute >= 0 AND start_minute < 1440 AND end_minute > 0 AND end_minute <= 1440
            AND start_minute <> end_minute)),
    CONSTRAINT ck_messages_dates CHECK (date_from IS NULL OR date_until IS NULL OR date_from <= date_until)
);

CREATE INDEX ix_messages_message_enabled ON messages_message (enabled);
