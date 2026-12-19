-- Playlist date ranges, exclusive pages and per-window refresh intervals (2026-12-19).
-- valid_from / valid_until: inclusive local dates in the target's time zone, either may be NULL (open end). A page is
-- eligible only on wall-clock dates inside the range; a range entirely in the past is shown as "expired" in the editor
-- (the page is kept). exclusive_page: while at least one eligible page is exclusive, only the eligible exclusive pages
-- rotate. refresh_minutes: how often the device fetches while the window is active and its page eligible.
ALTER TABLE core_page ADD COLUMN valid_from DATE;
ALTER TABLE core_page ADD COLUMN valid_until DATE;
ALTER TABLE core_page ADD COLUMN exclusive_page BOOLEAN DEFAULT FALSE NOT NULL;
ALTER TABLE core_page ADD CONSTRAINT ck_core_page_valid_range CHECK (
    valid_from IS NULL OR valid_until IS NULL OR valid_from <= valid_until);

ALTER TABLE core_page_window ADD COLUMN refresh_minutes INTEGER;
ALTER TABLE core_page_window ADD CONSTRAINT ck_core_page_window_refresh CHECK (
    refresh_minutes IS NULL OR refresh_minutes BETWEEN 1 AND 30);
