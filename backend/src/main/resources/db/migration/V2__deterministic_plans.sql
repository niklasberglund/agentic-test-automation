-- Plans are reviewed artifacts, not runtime negotiations.
--
-- Two changes, both consequences of dropping self-heal:
--
-- 1. plans.dependency_fingerprint — a digest over only the elements a plan references,
--    replacing the whole-repo fingerprint as the test of whether a stored plan is still
--    valid. cache_key no longer folds in the repo digest, so curating an unrelated screen
--    stops invalidating every plan on the app version.
--
--    Existing rows get '' — a value no real digest can take, so every pre-existing plan
--    reads as stale on its next resolve. That is the intended outcome: those plans were
--    generated under the old key and nobody has confirmed their mapping under the new
--    rules. The tester reviews, then DELETEs to accept a fresh generation.
--
-- 2. execution_runs.heal_attempts is gone, and the HEALED status with it. A run now
--    either passed or failed. Historical HEALED rows were passes that needed a replan
--    first; they are rewritten to PASSED so the column stays loadable as the enum.

ALTER TABLE plans ADD COLUMN dependency_fingerprint VARCHAR(128) NOT NULL DEFAULT '';

UPDATE execution_runs SET status = 'PASSED' WHERE status = 'HEALED';

ALTER TABLE execution_runs DROP COLUMN heal_attempts;
