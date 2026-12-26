-- Friends, private rooms and room invites (docs/api.md §4.5). Times are ms since the Unix epoch.
-- Additive only. No column can hold a playlist, stream, EPG or logo address, a credential, a
-- source id or a channel key: a room knows its channel by name and, when it has one, tvg-id.
-- Chat is never here; it lives in the room's Durable Object until the room closes.

CREATE TABLE IF NOT EXISTS friend_codes (
  user_id    TEXT NOT NULL PRIMARY KEY REFERENCES users (id),
  code_hash  TEXT NOT NULL UNIQUE
             CHECK (length(code_hash) = 64 AND code_hash NOT GLOB '*[^0-9a-f]*'),
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  CHECK (expires_at > created_at)
);

CREATE TABLE IF NOT EXISTS friendships (
  user_low     TEXT NOT NULL REFERENCES users (id),
  user_high    TEXT NOT NULL REFERENCES users (id),
  requested_by TEXT NOT NULL REFERENCES users (id),
  status       TEXT NOT NULL CHECK (status IN ('pending', 'accepted', 'declined')),
  created_at   INTEGER NOT NULL,
  expires_at   INTEGER,   -- pending: request lapses; declined: tombstone lapses
  responded_at INTEGER,   -- accepted or declined: when
  PRIMARY KEY (user_low, user_high),
  CHECK (user_low < user_high),
  CHECK (requested_by IN (user_low, user_high)),
  CHECK (
    (status = 'pending'  AND expires_at IS NOT NULL AND expires_at > created_at
                         AND responded_at IS NULL)
    OR (status = 'accepted' AND expires_at IS NULL AND responded_at IS NOT NULL)
    OR (status = 'declined' AND expires_at IS NOT NULL AND responded_at IS NOT NULL
                            AND expires_at > responded_at)
  )
);
CREATE INDEX IF NOT EXISTS friendships_by_high ON friendships (user_high);
CREATE INDEX IF NOT EXISTS friendships_pending_by_requester ON friendships (requested_by)
  WHERE status = 'pending';

CREATE TABLE IF NOT EXISTS rooms (
  id                TEXT NOT NULL PRIMARY KEY,
  owner_id          TEXT NOT NULL REFERENCES users (id),
  name              TEXT NOT NULL CHECK (length(name) BETWEEN 1 AND 40
                      AND instr(name, '://') = 0 AND instr(lower(name), 'www.') = 0),
  status            TEXT NOT NULL CHECK (status IN ('open', 'closed')),
  control_mode      TEXT NOT NULL DEFAULT 'owner' CHECK (control_mode IN ('owner', 'members')),
  channel_name      TEXT CHECK (channel_name IS NULL OR (length(channel_name) BETWEEN 1 AND 80
                      AND instr(channel_name, '://') = 0
                      AND instr(lower(channel_name), 'www.') = 0)),
  -- Backstop only: the Worker validates tvgId first. A base of 1-64 characters from
  -- A-Z a-z 0-9 . _ + -, then at most one "@" and a feed of 1-32 letters or digits.
  channel_tvg_id    TEXT CHECK (channel_tvg_id IS NULL OR (
                      instr(lower(channel_tvg_id), 'www.') = 0 AND
                      CASE WHEN instr(channel_tvg_id, '@') = 0
                        THEN length(channel_tvg_id) BETWEEN 1 AND 64
                             AND channel_tvg_id NOT GLOB '*[^-A-Za-z0-9._+]*'
                        ELSE instr(channel_tvg_id, '@') BETWEEN 2 AND 65
                             AND substr(channel_tvg_id, 1, instr(channel_tvg_id, '@') - 1)
                                   NOT GLOB '*[^-A-Za-z0-9._+]*'
                             AND length(channel_tvg_id) - instr(channel_tvg_id, '@') BETWEEN 1 AND 32
                             AND substr(channel_tvg_id, instr(channel_tvg_id, '@') + 1)
                                   NOT GLOB '*[^A-Za-z0-9]*'
                      END)),
  state_rev         INTEGER NOT NULL DEFAULT 0 CHECK (state_rev >= 0),
  state_updated_at  INTEGER,
  state_updated_by  TEXT REFERENCES users (id),
  created_at        INTEGER NOT NULL,
  expires_at        INTEGER NOT NULL,
  closed_at         INTEGER,
  CHECK (expires_at > created_at),
  CHECK ((status = 'open' AND closed_at IS NULL) OR (status = 'closed' AND closed_at IS NOT NULL)),
  CHECK (channel_name IS NOT NULL OR channel_tvg_id IS NULL),
  CHECK ((state_rev = 0) = (state_updated_at IS NULL)),
  CHECK ((state_updated_at IS NULL) = (state_updated_by IS NULL))
);
CREATE UNIQUE INDEX IF NOT EXISTS rooms_one_open_per_owner ON rooms (owner_id) WHERE status = 'open';
CREATE INDEX IF NOT EXISTS rooms_by_owner ON rooms (owner_id, status);

CREATE TABLE IF NOT EXISTS room_members (
  room_id   TEXT NOT NULL REFERENCES rooms (id),
  user_id   TEXT NOT NULL REFERENCES users (id),
  role      TEXT NOT NULL CHECK (role IN ('owner', 'member')),
  joined_at INTEGER NOT NULL,
  PRIMARY KEY (room_id, user_id)
);
CREATE UNIQUE INDEX IF NOT EXISTS room_members_one_owner ON room_members (room_id) WHERE role = 'owner';
CREATE INDEX IF NOT EXISTS room_members_by_user ON room_members (user_id);

CREATE TABLE IF NOT EXISTS room_invites (
  room_id    TEXT NOT NULL REFERENCES rooms (id),
  invitee_id TEXT NOT NULL REFERENCES users (id),
  inviter_id TEXT NOT NULL REFERENCES users (id),
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,   -- copied from rooms.expires_at
  PRIMARY KEY (room_id, invitee_id),
  CHECK (invitee_id <> inviter_id),
  CHECK (expires_at > created_at)
);
CREATE INDEX IF NOT EXISTS room_invites_by_invitee ON room_invites (invitee_id, expires_at);
