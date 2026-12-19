-- M9 final review.
-- 1. Optimistic versioning of commutes: PUT /api/admin/transit/commutes/{id} carries the version the form was loaded
--    with; a stale one is answered 409 conflict with the current commute (as messages, meal plan and to-dos do).
ALTER TABLE transit_commute ADD COLUMN version INTEGER DEFAULT 0 NOT NULL;

-- 2. Module lock rows: creating a commute (provider) counts the existing ones under the row lock of 'commutes'
--    ('providers'), so two concurrent creates cannot both pass the limit (the same pattern as core_lock 'persons').
CREATE TABLE transit_lock (
    lock_name VARCHAR(32) NOT NULL,
    CONSTRAINT pk_transit_lock PRIMARY KEY (lock_name)
);
INSERT INTO transit_lock (lock_name) VALUES ('commutes'), ('providers');
