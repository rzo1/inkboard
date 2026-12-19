-- M7: optimistic lock of the playlist editor. Incremented on every change of the playlist of a target:
-- a saved playlist (order, enabled flags, time windows) and every page created, deleted, reordered,
-- enabled or disabled. A PUT with an older version answers 409 conflict.
ALTER TABLE core_target ADD COLUMN playlist_version INTEGER DEFAULT 0 NOT NULL;
