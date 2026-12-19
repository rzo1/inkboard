-- M4: meal plan. Slots (columns of the week plan) and one entry per date and slot.
-- Standard SQL only. Points in time are epoch milliseconds (BIGINT, UTC); dates are local calendar
-- dates (DATE), the week view and the widget interpret them in the target's time zone.
-- The schema is owned by Flyway; OpenJPA never creates or alters tables.
-- Lengths: the application limits texts in Unicode code points (slot names 40, meal text 200,
-- notes 2000); a code point is at most two UTF-16 units, so the columns are twice as long.

CREATE TABLE mealplan_slot (
    id          VARCHAR(32)  NOT NULL,
    name_de     VARCHAR(80)  NOT NULL,
    name_en     VARCHAR(80)  NOT NULL,
    sort_order  INTEGER      NOT NULL,
    active      BOOLEAN      NOT NULL,
    CONSTRAINT pk_mealplan_slot PRIMARY KEY (id)
);

-- Identity is (entry_date, slot_id): the primary key. INSERT ... WHERE NOT EXISTS relies on it to
-- stay atomic under concurrent requests (a second insert of the same key fails, never duplicates).
CREATE TABLE mealplan_entry (
    entry_date  DATE          NOT NULL,
    slot_id     VARCHAR(32)   NOT NULL,
    meal_text   VARCHAR(400)  NOT NULL,
    notes       VARCHAR(4000),
    updated_ms  BIGINT        NOT NULL,
    CONSTRAINT pk_mealplan_entry PRIMARY KEY (entry_date, slot_id),
    CONSTRAINT fk_mealplan_entry_slot FOREIGN KEY (slot_id) REFERENCES mealplan_slot (id)
);

-- slot deletion checks for entries; the primary key starts with the date, so it does not help there
CREATE INDEX ix_mealplan_entry_slot ON mealplan_entry (slot_id);
