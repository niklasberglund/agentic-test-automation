-- Custom domain tools: things the app under test cannot do to itself.
--
-- The rows here are a *cache of what the test suite declared*, not a source of truth. The
-- tools are code on the runner's classpath; the runner sends its manifest with every
-- /api/plans/resolve, and that is what a plan is grounded and validated against. This table
-- exists so the web UI has a catalog to render between runs, and so a tool that disappeared
-- from the suite stays visible instead of leaving plans that call a name nobody can explain.
--
-- Scoped per app version, like views and elements: the same suite pointed at a different
-- build is a different repository, and its tools may legitimately differ.
CREATE TABLE tools (
    id             VARCHAR(64)   PRIMARY KEY,
    app_version_id VARCHAR(64)   NOT NULL,
    ref            VARCHAR(256)  NOT NULL,
    description    VARCHAR(2048) NOT NULL,
    -- Serialized List<ToolParamDto>. Opaque to SQL: nothing queries inside it, and the shape
    -- is owned by :core-model, so a column per field would only be a second place to migrate.
    params_json    TEXT          NOT NULL,
    last_seen_at   BIGINT        NOT NULL
);

CREATE UNIQUE INDEX ux_tools_version_ref ON tools (app_version_id, ref);

-- A tool step leaves no screenshot, so what the tool said is the only evidence it ran.
ALTER TABLE step_results ADD COLUMN tool_output VARCHAR(4096);
