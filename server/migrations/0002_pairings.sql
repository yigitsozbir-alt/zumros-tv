-- A TV that waits for the administrator to assign it to an account (docs/api.md, pairing).
-- The TV keeps a random secret and shows a short code; the admin types the code in the
-- panel. Neither is stored in clear. Rows live at most 15 minutes and are deleted when used.
CREATE TABLE pairings (
  id          TEXT PRIMARY KEY,
  code_hash   TEXT NOT NULL UNIQUE,  -- HMAC-SHA256(PEPPER, "code:" + normalized code), hex
  secret_hash TEXT NOT NULL,         -- SHA-256 hex of the TV's secret (base64)
  name        TEXT NOT NULL,
  platform    TEXT NOT NULL CHECK (platform IN ('android-tv', 'android-phone')),
  app_version TEXT,
  created_at  INTEGER NOT NULL,
  expires_at  INTEGER NOT NULL,
  user_id     TEXT REFERENCES users (id), -- set when the admin approves
  approved_by TEXT,
  approved_at INTEGER
);
CREATE INDEX pairings_by_expiry ON pairings (expires_at);
