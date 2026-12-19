-- M7: the cell grid ("<columns>x<rows>") the page's current layout version was made on. A rotation that does not
-- move a page keeps its version, so a save that does not name its grid is checked against this stamp.
-- NULL: unknown (pages from before this migration), no check.
ALTER TABLE core_page ADD COLUMN layout_grid VARCHAR(16);
