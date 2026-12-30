-- Every source has one owner, and only the owner uses it (docs/api.md §4.4). Additive only:
-- the code before this migration never reads these columns.

-- NULL marks a source from before ownership. It stays usable for the accounts in
-- source_access until the administrator gives it to one of them; nothing new can be shared.
ALTER TABLE sources ADD COLUMN owner_id TEXT REFERENCES users (id);
-- HMAC of the provider account (host, path, credentials). One provider account belongs to one
-- ZUMROS account; no route returns this value.
ALTER TABLE sources ADD COLUMN cred_fp TEXT;
CREATE INDEX IF NOT EXISTS sources_by_owner ON sources (owner_id, position, name, id);
CREATE INDEX IF NOT EXISTS sources_by_cred_fp ON sources (cred_fp);
