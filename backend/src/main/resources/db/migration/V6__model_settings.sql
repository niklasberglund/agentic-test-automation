-- The model is the operator's choice, not a compile-time constant.
--
-- Plan generation and element naming each pick their own model, from a curated list served by
-- GET /api/models, and both now go to OpenRouter rather than Anthropic's API directly.
--
-- Key/value rather than a column per setting: these are two operator preferences, not domain
-- entities, and the next one should not cost a migration. No rows are seeded — an absent row
-- means "not chosen", and ModelSettingsService resolves that through the OPENROUTER_*_MODEL env
-- vars to the catalog default, which is the model that was compiled in before this existed.
--
-- WHAT THIS COSTS, ONCE: every stored plan re-plans on its next resolve.
--
-- PlanCacheKey folds the model string into the key, and the string changes from `claude-opus-5`
-- to `anthropic/claude-opus-5` — the same model reached by a different route, but not the same
-- string. A changed key is a cache *miss*, not a superseded plan, so unlike the dependency drift
-- in V2 it produces no drift log and `generation` restarts at 1. That is the honest reading:
-- nothing about the stored mapping is known to be wrong, but nothing links it to the new key
-- either. Existing plan rows are left in place under their old keys as provenance.
--
-- This is also what happens, by design, every time the planner model is changed from the UI. A
-- different model writes a different plan; pretending otherwise would make `plans.model` a lie.

CREATE TABLE settings (
    key   VARCHAR(64)  PRIMARY KEY,
    value VARCHAR(256) NOT NULL
);
