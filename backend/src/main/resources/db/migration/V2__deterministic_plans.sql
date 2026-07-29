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
--    re-plans once on its next resolve and is stable from then on. Those plans were
--    generated under the old key, so their dependency set was never recorded and cannot be
--    reconstructed; regenerating is the only way to establish one.
--
-- 2. execution_runs.heal_attempts is gone, and the HEALED status with it. A run now
--    either passed or failed. Historical HEALED rows were passes that needed a replan
--    first; they are rewritten to PASSED so the column stays loadable as the enum.

ALTER TABLE plans ADD COLUMN dependency_fingerprint VARCHAR(128) NOT NULL DEFAULT '';

UPDATE execution_runs SET status = 'PASSED' WHERE status = 'HEALED';

ALTER TABLE execution_runs DROP COLUMN heal_attempts;
