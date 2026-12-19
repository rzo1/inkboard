-- Follow-up after the M6 merge: optional addressee persons of a message (person marker shown in the widget).
-- Standard SQL only. No rows = the message is for everybody.
-- Both foreign keys cascade: deleting a message removes its addressees; deleting a person removes it from
-- every message's addressees and the message stays (the module's PersonDeletionHook does the same explicitly
-- inside the deleting transaction; the cascade is the safety net for a concurrent assignment).

CREATE TABLE messages_addressee (
    message_id  VARCHAR(36) NOT NULL,
    person_id   BIGINT      NOT NULL,
    CONSTRAINT pk_messages_addressee PRIMARY KEY (message_id, person_id),
    CONSTRAINT fk_messages_addressee_message FOREIGN KEY (message_id)
        REFERENCES messages_message (id) ON DELETE CASCADE,
    CONSTRAINT fk_messages_addressee_person FOREIGN KEY (person_id)
        REFERENCES core_person (id) ON DELETE CASCADE
);

CREATE INDEX ix_messages_addressee_person ON messages_addressee (person_id);
