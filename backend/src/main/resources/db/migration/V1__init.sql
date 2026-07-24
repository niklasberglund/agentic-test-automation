-- M1 schema. Dialect-neutral SQL: SQLite today, Postgres from M2 (see the plan's
-- persistence section). Column names/types mirror :backend's Exposed tables in db/Tables.kt.

CREATE TABLE apps (
    id          VARCHAR(64)  NOT NULL PRIMARY KEY,
    name        VARCHAR(256) NOT NULL,
    platform    VARCHAR(32)  NOT NULL,
    created_at  BIGINT       NOT NULL
);
CREATE UNIQUE INDEX ux_apps_name ON apps (name);

CREATE TABLE app_versions (
    id          VARCHAR(64)  NOT NULL PRIMARY KEY,
    app_id      VARCHAR(64)  NOT NULL,
    label       VARCHAR(128) NOT NULL,
    created_at  BIGINT       NOT NULL
);
CREATE UNIQUE INDEX ux_app_versions_app_label ON app_versions (app_id, label);

CREATE TABLE views (
    id               VARCHAR(64)   NOT NULL PRIMARY KEY,
    app_version_id   VARCHAR(64)   NOT NULL,
    slug             VARCHAR(128)  NOT NULL,
    description      VARCHAR(2048) NOT NULL,
    fingerprint      VARCHAR(128)  NOT NULL,
    source           VARCHAR(16)   NOT NULL,
    status           VARCHAR(16)   NOT NULL,
    screenshot_blob  VARCHAR(128),
    page_source_blob VARCHAR(128),
    created_at       BIGINT        NOT NULL
);
-- Snapshot dedup key: one view per structural fingerprint within an app version.
CREATE UNIQUE INDEX ux_views_version_fingerprint ON views (app_version_id, fingerprint);
CREATE UNIQUE INDEX ux_views_version_slug ON views (app_version_id, slug);

CREATE TABLE elements (
    id           VARCHAR(64)   NOT NULL PRIMARY KEY,
    view_id      VARCHAR(64)   NOT NULL,
    slug         VARCHAR(128)  NOT NULL,
    description  VARCHAR(2048) NOT NULL,
    kind         VARCHAR(32)   NOT NULL,
    bbox_x       INT,
    bbox_y       INT,
    bbox_w       INT,
    bbox_h       INT,
    status       VARCHAR(16)   NOT NULL,
    created_at   BIGINT        NOT NULL
);
CREATE UNIQUE INDEX ux_elements_view_slug ON elements (view_id, slug);

CREATE TABLE locators (
    id             VARCHAR(64)   NOT NULL PRIMARY KEY,
    element_id     VARCHAR(64)   NOT NULL,
    strategy       VARCHAR(32)   NOT NULL,
    value          VARCHAR(2048) NOT NULL,
    priority       INT           NOT NULL,
    success_count  INT           NOT NULL,
    failure_count  INT           NOT NULL
);
CREATE INDEX ix_locators_element ON locators (element_id, priority);

-- Populated from M2 (autonomous crawl); the table exists from M1 so the schema is stable.
CREATE TABLE transitions (
    id                 VARCHAR(64) NOT NULL PRIMARY KEY,
    from_view_id       VARCHAR(64) NOT NULL,
    to_view_id         VARCHAR(64) NOT NULL,
    trigger_element_id VARCHAR(64),
    created_at         BIGINT      NOT NULL
);
CREATE INDEX ix_transitions_from ON transitions (from_view_id);

-- Persisted mirror of the authored `*.test.md`, refreshed on each resolve.
CREATE TABLE test_definitions (
    id              VARCHAR(64)   NOT NULL PRIMARY KEY,
    app_version_id  VARCHAR(64)   NOT NULL,
    test_key        VARCHAR(256)  NOT NULL,
    nl_name         VARCHAR(1024) NOT NULL,
    nl_steps        TEXT          NOT NULL,
    updated_at      BIGINT        NOT NULL
);
CREATE UNIQUE INDEX ux_test_definitions_version_key ON test_definitions (app_version_id, test_key);

CREATE TABLE plans (
    id               VARCHAR(64)  NOT NULL PRIMARY KEY,
    cache_key        VARCHAR(128) NOT NULL,
    test_key         VARCHAR(256) NOT NULL,
    app_version_id   VARCHAR(64)  NOT NULL,
    plan_json        TEXT         NOT NULL,
    status           VARCHAR(16)  NOT NULL,
    repo_fingerprint VARCHAR(128) NOT NULL,
    model            VARCHAR(64)  NOT NULL,
    prompt_version   VARCHAR(32)  NOT NULL,
    generation       INT          NOT NULL,
    created_at       BIGINT       NOT NULL
);
-- Superseded plans are kept for history, so the cache key is not unique on its own:
-- lookups select the ACTIVE row for a cache key.
CREATE INDEX ix_plans_cache_key_status ON plans (cache_key, status);
CREATE INDEX ix_plans_test_key ON plans (test_key);

CREATE TABLE execution_runs (
    id            VARCHAR(64) NOT NULL PRIMARY KEY,
    plan_id       VARCHAR(64) NOT NULL,
    status        VARCHAR(16) NOT NULL,
    heal_attempts INT         NOT NULL,
    created_at    BIGINT      NOT NULL
);
CREATE INDEX ix_execution_runs_plan ON execution_runs (plan_id);

CREATE TABLE step_results (
    id              VARCHAR(64)   NOT NULL PRIMARY KEY,
    run_id          VARCHAR(64)   NOT NULL,
    step_id         VARCHAR(64)   NOT NULL,
    used_locator_id VARCHAR(64),
    passed          INT           NOT NULL,
    message         VARCHAR(2048)
);
CREATE INDEX ix_step_results_run ON step_results (run_id);
-- Feeds locator health (success/failure counts on `locators`).
CREATE INDEX ix_step_results_locator ON step_results (used_locator_id);
