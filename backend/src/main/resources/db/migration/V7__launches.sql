-- A launch is one invocation of the suite, and the thing a run can now say it belonged to.
--
-- REPORTINGPLAN.md §1 specified this as V6; V6 went to model settings first, so it is V7. The
-- design decisions there carry over unchanged:
--
--  * `sequence` is minted by the backend, per app version, at POST /api/launches. The client
--    cannot number launches without a round trip anyway, and two machines both claiming #42 is
--    the failure that numbering exists to prevent.
--  * `execution_runs.launch_id` is nullable **permanently**. A suite run from a terminal or an
--    IDE has no launch and never will; that is the ad-hoc bucket the report already draws, not
--    a transition state to be migrated away.
--  * No verdict column. Whether a launch passed is derived from its runs, so there is no way
--    for the two to disagree.
--  * `trigger` is deliberately unmodelled free text — a command line or a CI job name.
--
-- The three process columns go beyond §1, which assumed the suite opens its own launch and the
-- backend never sees the process. Now that POST /api/launches can *spawn* the suite, there are
-- facts only the spawner holds: that the process exited 1 having reported nothing, or never
-- started at all. Those are not a verdict — an empty run list cannot tell "the suite crashed on
-- startup" from "the tag matched no tests", and that difference is the whole diagnostic value of
-- pressing the button. They stay null forever on a launch nobody spawned.

CREATE TABLE launches (
    id             VARCHAR(64) PRIMARY KEY,
    app_version_id VARCHAR(64) NOT NULL,
    sequence       INTEGER     NOT NULL,
    started_at     BIGINT      NOT NULL,
    trigger        VARCHAR(256),
    tag_selection  VARCHAR(256),
    finished_at    BIGINT,
    exit_code      INTEGER,
    failure        VARCHAR(2048)
);

CREATE INDEX ix_launches_version ON launches (app_version_id, started_at);

ALTER TABLE execution_runs ADD COLUMN launch_id VARCHAR(64);

CREATE INDEX ix_execution_runs_launch ON execution_runs (launch_id);
