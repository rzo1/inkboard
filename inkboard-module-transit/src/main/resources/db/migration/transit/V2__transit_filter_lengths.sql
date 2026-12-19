-- Whole-codebase review 2026-12-07: the commute filter lists are validated as at most 20 entries of at most
-- 100 characters each (CommuteInput) and stored joined with '\n', i.e. up to 20 * 100 + 19 = 2019 characters.
-- V1 declared 1000 (destinations, via, lines) and 500 (platforms), so a list the API accepts failed at the
-- database with 22001 (HTTP 500). The columns now hold every value the validation lets through.
ALTER TABLE transit_commute ALTER COLUMN dest_filter TYPE VARCHAR(2100);
ALTER TABLE transit_commute ALTER COLUMN via_filter TYPE VARCHAR(2100);
ALTER TABLE transit_commute ALTER COLUMN line_filter TYPE VARCHAR(2100);
ALTER TABLE transit_commute ALTER COLUMN platform_filter TYPE VARCHAR(2100);
