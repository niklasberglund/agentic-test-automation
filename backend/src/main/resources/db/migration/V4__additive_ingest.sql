-- A re-capture of a known screen adds the elements it revealed.
--
-- Until now `ingestSnapshot`'s dedup branch refreshed the blobs and nothing else, so the
-- only elements a view ever had were the ones visible in the single capture that created
-- it. Anything below the fold of a scrollable screen was unreachable: capturing it again
-- further down either deduped (same fingerprint, elements discarded) or minted a second
-- view of the same screen.
--
-- elements.identity_key is what makes the dedup branch able to tell "already stored" from
-- "new this time". It is the element's best non-XPath locator plus an occurrence ordinal —
-- see ElementIdentity in crawler-core for why that, and not a hash of every attribute.
--
-- Existing rows get NULL, which cannot be produced by a capture. A view whose elements are
-- *all* NULL is pre-migration and is left on the old blobs-only path: its rows cannot be
-- matched, so reconciling would append a duplicate of every element it already has.
-- Deleting and re-capturing such a view opts it in. New captures are unaffected.
ALTER TABLE elements ADD COLUMN identity_key VARCHAR(2100);

CREATE INDEX ix_elements_view_identity ON elements (view_id, identity_key);
