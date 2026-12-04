-- A project's free-form label (#505), stored alongside its display name and description, both as
-- a draft (mutable) copy on projects and as a per-version published snapshot. New field — nothing
-- to backfill from.
ALTER TABLE projects
    ADD COLUMN draft_label VARCHAR(255);

ALTER TABLE project_versions
    ADD COLUMN label VARCHAR(255);
