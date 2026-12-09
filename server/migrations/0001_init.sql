-- ZUMROS TV schema, version 1 (docs/backend.md §4). Times are milliseconds since the epoch.

CREATE TABLE users (
  id             TEXT PRIMARY KEY,
  username       TEXT NOT NULL UNIQUE,
  display_name   TEXT NOT NULL,
  role           TEXT NOT NULL CHECK (role IN ('admin', 'user')),
  disabled       INTEGER NOT NULL DEFAULT 0 CHECK (disabled IN (0, 1)),
  -- KDF parameters chosen by the client, and base64 of HMAC-SHA256(PEPPER, authKey).
  -- All three are NULL until the user sets a password.
  kdf_salt       TEXT,
  kdf_iterations INTEGER,
  auth_hash      TEXT,
  created_at     INTEGER NOT NULL
);

CREATE TABLE devices (
  id           TEXT PRIMARY KEY,
  user_id      TEXT NOT NULL REFERENCES users (id),
  name         TEXT NOT NULL,
  platform     TEXT NOT NULL CHECK (platform IN ('android-tv', 'android-phone', 'web')),
  app_version  TEXT,
  token_hash   TEXT NOT NULL UNIQUE, -- SHA-256 hex of the session token
  created_at   INTEGER NOT NULL,
  last_seen_at INTEGER NOT NULL,
  expires_at   INTEGER,              -- panel sessions only; Android devices expire by last_seen_at
  revoked_at   INTEGER
);
CREATE INDEX devices_by_user ON devices (user_id, created_at);

CREATE TABLE codes (
  hash       TEXT PRIMARY KEY,       -- HMAC-SHA256(PEPPER, "code:" + normalized code), hex
  kind       TEXT NOT NULL CHECK (kind IN ('invite', 'signin')),
  user_id    TEXT NOT NULL REFERENCES users (id),
  created_by TEXT,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  used_at    INTEGER
);
CREATE INDEX codes_by_user ON codes (user_id, kind);

CREATE TABLE sources (
  id                   TEXT PRIMARY KEY,
  name                 TEXT NOT NULL,
  kind                 TEXT NOT NULL CHECK (kind IN ('m3u', 'xtream')),
  enabled              INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
  position             INTEGER NOT NULL DEFAULT 0,
  version              INTEGER NOT NULL DEFAULT 1,
  config               TEXT NOT NULL, -- "v1:" + base64(iv) + ":" + base64(AES-256-GCM ciphertext)
  display_host         TEXT NOT NULL,
  display_username     TEXT,
  created_at           INTEGER NOT NULL,
  updated_at           INTEGER NOT NULL,
  refresh_requested_at INTEGER,
  test_at              INTEGER,
  test_outcome         TEXT,
  test_http_status     INTEGER,
  test_latency_ms      INTEGER
);

CREATE TABLE source_access (
  source_id TEXT NOT NULL REFERENCES sources (id),
  user_id   TEXT NOT NULL REFERENCES users (id),
  PRIMARY KEY (source_id, user_id)
);
CREATE INDEX source_access_by_user ON source_access (user_id);

CREATE TABLE documents (
  user_id    TEXT NOT NULL,
  name       TEXT NOT NULL,          -- "settings" or "lineup:<sourceId>"
  rev        INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  body       TEXT NOT NULL,          -- the document as JSON text
  PRIMARY KEY (user_id, name)
);

CREATE TABLE history (
  id              INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id         TEXT NOT NULL,
  device_id       TEXT NOT NULL,
  source_id       TEXT NOT NULL,
  channel_key     TEXT NOT NULL,
  channel_name    TEXT NOT NULL,
  started_at      INTEGER NOT NULL,
  watched_seconds INTEGER NOT NULL
);
CREATE INDEX history_by_user ON history (user_id, started_at);

CREATE TABLE events (
  id          INTEGER PRIMARY KEY AUTOINCREMENT,
  at          INTEGER NOT NULL,
  user_id     TEXT NOT NULL,
  device_id   TEXT NOT NULL,
  kind        TEXT NOT NULL,
  source_id   TEXT,
  channel_key TEXT,
  code        TEXT,
  detail      TEXT,                  -- addresses already replaced with <url>
  stats       TEXT                   -- JSON, playlist_loaded only
);
CREATE INDEX events_by_kind ON events (kind, id);
CREATE INDEX events_by_source ON events (source_id, kind, id);

CREATE TABLE audit (
  id              INTEGER PRIMARY KEY AUTOINCREMENT,
  at              INTEGER NOT NULL,
  actor_user_id   TEXT,
  actor_username  TEXT,
  actor_device_id TEXT,
  action          TEXT NOT NULL,
  target_type     TEXT,
  target_id       TEXT,
  detail          TEXT               -- JSON; never secrets, codes, tokens or addresses
);

CREATE TABLE rate_limits (
  key          TEXT PRIMARY KEY,
  window_start INTEGER NOT NULL,
  count        INTEGER NOT NULL
);

CREATE TABLE meta (
  key   TEXT PRIMARY KEY,
  value INTEGER NOT NULL
);
INSERT INTO meta (key, value) VALUES ('catalog_rev', 1), ('catalog_changed_at', 0);
