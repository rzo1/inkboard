-- Optimistic lock of the device settings (admin UI "Geräte" detail page): incremented by every change of a
-- target's settings. A PUT /api/admin/targets/{id} with an older "version" answers 409 conflict + current target.
-- The version is optional in the request (clients without it keep the last-writer-wins merge).
ALTER TABLE core_target ADD COLUMN settings_version INTEGER DEFAULT 0 NOT NULL;
