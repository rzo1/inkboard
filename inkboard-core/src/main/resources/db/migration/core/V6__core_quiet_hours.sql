-- M9: night quiet hours per target (battery). Minutes of the day in the target's local wall time; start inclusive,
-- end exclusive, end <= start is an overnight span. Both NULL: no quiet hours. Existing targets keep their behaviour
-- (NULL); new targets get 23:00-05:00 from the application (TargetData.DEFAULT_QUIET_HOURS).
ALTER TABLE core_target ADD COLUMN quiet_start_min INTEGER;
ALTER TABLE core_target ADD COLUMN quiet_end_min INTEGER;
ALTER TABLE core_target ADD CONSTRAINT ck_core_target_quiet CHECK (
    (quiet_start_min IS NULL AND quiet_end_min IS NULL)
    OR (quiet_start_min BETWEEN 0 AND 1439 AND quiet_end_min BETWEEN 0 AND 1439 AND quiet_start_min <> quiet_end_min));
