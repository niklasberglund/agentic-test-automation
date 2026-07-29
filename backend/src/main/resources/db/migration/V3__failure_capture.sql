-- Failure diagnostics: what the screen actually looked like when a step failed.
--
-- Captured only for the step that failed (execution stops there), so these are null on every
-- other row — including on a failed step whose device could not be read, since losing the
-- diagnostic must never turn a test failure into a capture failure.
--
-- They are blob hashes, not bytes: `BlobStore` is content-addressed under data/blobs/, served
-- by GET /api/blobs/{hash}. Two runs that fail on the identical screen share one file.
--
-- This is the piece the run storyboard was missing. For a passing step it draws the
-- repository's screenshot of the view, which is correct and free; for a failing one that
-- picture shows the screen the plan *expected*, which in the common failure — the app was
-- somewhere else entirely — is a confident lie.

ALTER TABLE step_results ADD COLUMN failure_screenshot_blob VARCHAR(128);
ALTER TABLE step_results ADD COLUMN failure_page_source_blob VARCHAR(128);
