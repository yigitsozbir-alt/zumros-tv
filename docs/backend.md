# ZUMROS TV backend

The backend serves `docs/api.md` and the admin panel from one Cloudflare Worker with a D1
(SQLite) database. Code: `server/`. Admin panel: `admin/`, built into `admin/dist` and served
by the same Worker. Security design: `docs/security.md`. Deployment: `docs/deployment.md`.

## 1. Platform decision (2026-12-09)

The owner's directive preferred Firebase (Authentication, Firestore, Cloud Functions, Secret
Manager) and allowed a better alternative for cost, security or maintainability if explained
first. This is that explanation.

| Need | Firebase | Cloudflare Workers + D1 (chosen) |
|---|---|---|
| Server-side code (authorization, encryption of source credentials, device revocation) | Cloud Functions, which need the **Blaze pay-as-you-go plan with a billing account** | Workers Free plan, no billing account |
| Secrets | Secret Manager: billed per secret version and access beyond a small free tier | Worker secrets, free |
| Database | Firestore; rules or Functions for authorization | D1 (SQLite), authorization in one place: the Worker |
| Admin panel hosting | Firebase Hosting | Same Worker (static assets): one origin, no CORS, one deployment |
| Android client | Firebase SDKs (Auth, Firestore) add megabytes and background threads on a low-memory TV stick | Plain HTTPS + JSON over the app's existing OkHttp; no new Android dependency |
| Running the whole backend in automated tests | Emulator suite (Java + downloaded emulator jars) | `workerd` from npm; tests run on every CI run and in a plain container |

The directive also says not to activate paid services without authorization, and Cloud
Functions cannot run without one. Workers + D1 do everything required on the free plan.

The clients talk to a versioned REST API (`/api/v1`), not to a vendor SDK, so the backend
can be moved later without changing the apps' data model.

**Facts the owner should check on the day of deployment**, because this session could not
reach the providers' documentation: the Workers Free plan's CPU limit per request (10 ms
when this was written) and daily request allowance, D1's free storage and row allowances, and
which outbound ports a Worker may connect to (it matters only for the source page's "Test et"
button, §6). Nothing in the design depends on a paid feature.

### CPU budget

On the Free plan a request has about 10 ms of CPU. Every route is designed to fit:
- No password hashing on the server: clients run PBKDF2, the server one HMAC (`docs/security.md` §3).
- The server never downloads or parses playlists. Devices parse them and report counts
  (`/me/reports`); the admin's health view shows those reports.
- Synced documents are stored as received after a size and shape check; merging happens on
  the clients (§5).
- The heaviest request is a lineup document of up to 1 MB: one `JSON.parse`.

## 2. Layout

```
server/
  wrangler.toml          Worker config; D1 binding DB; assets ../admin/dist (binding ASSETS)
  migrations/            D1 schema, applied in order by wrangler
  src/index.ts           fetch handler: /api/v1/* → API router; everything else → admin SPA
  src/…                  router, HTTP helpers, auth, crypto, validation, rate limits, audit, routes
  test/                  Vitest in workerd (@cloudflare/vitest-plugin) with a local D1
admin/                   Vite + React + TypeScript single-page app (README, docs/deployment.md)
```

No runtime npm dependency in the Worker: routing, validation and crypto use the platform
(Web Crypto, `fetch`). Dev dependencies only: TypeScript, Wrangler, Vitest, the Cloudflare
Vitest plugin and the Workers types.

## 3. Configuration

| Name | Kind | Purpose |
|---|---|---|
| `DB` | D1 binding | The database |
| `ASSETS` | Assets binding | The built admin panel |
| `PEPPER` | Secret, base64 of 32 random bytes | HMAC key for stored password keys, code hashes and fake salts |
| `SOURCE_KEY` | Secret, base64 of 32 random bytes | AES-256-GCM key for source addresses and credentials |
| `BOOTSTRAP_TOKEN` | Secret, ≥ 32 characters, optional | Allows `POST /setup` once; delete it after setup |
| `MAX_USERS` | Variable, `10` in `wrangler.toml`; `2` when not set | Account cap |
| `ROOMS` | Durable Object binding | One object per open Watch Party room: its WebSockets and its chat |
| `INBOX` | Durable Object binding | One object per account whose app is on a TV's screen: the WebSockets that say something is new. It stores nothing |

Secrets are set with `wrangler secret put`; for local development they go in
`server/.dev.vars`, which git ignores. Tests use fixed fake values defined in the test
config. Losing `PEPPER` invalidates every password (reset them with invites); losing
`SOURCE_KEY` makes stored sources unreadable (enter them again). Rotation steps:
`docs/operations.md`.

## 4. Data model (D1)

| Table | Holds |
|---|---|
| `users` | id, username, display name, role, disabled, KDF salt and iterations, `HMAC(PEPPER, authKey)` |
| `devices` | id, user, name, platform, app version, SHA-256 of its token, created/last seen/expiry/revoked times |
| `codes` | `HMAC(PEPPER, code)`, kind (`invite`/`signin`), user, creator, expiry, use time |
| `sources` | id, name, kind, enabled, position, version, **encrypted config**, display host and masked username, times, last test result |
| `source_access` | (source, user) pairs: who uses a source from before ownership. For an owned source its owner alone: this version does not read them, and the one before ownership, if it ever has to run again, then shows each source to its owner only |
| `friend_codes`, `friendships` | hash of a friend code and its expiry; a pair of accounts and the state of their friendship |
| `rooms`, `room_members`, `room_invites` | a room's name, owner, end, who may change the channel, and the channel's name and `tvg-id` |
| `documents` | (user, name) → revision, time, JSON body. Names: `settings`, `lineup:<sourceId>` |
| `history` | per-user playback history, newest 500 per user kept |
| `events` | device reports, newest 2 000 kept |
| `audit` | administrative and sign-in events, newest 5 000 kept; apart from them, the newest 5 000 accesses of the administrator to another account, which `account_id` names |
| `rate_limits` | fixed-window counters by key |
| `meta` | `catalog_rev`, the catalog revision counter |

`devices.last_seen_at` is written at most once per 5 minutes per device to keep writes low.
Retention trimming runs inside the request that inserts (every 50th insert), never on a timer.

**Source config encryption.** `config = "v1:" + base64(iv) + ":" + base64(ciphertext)`,
AES-256-GCM with a random 12-byte IV per write and additional data `source:<id>`. The
plaintext is the JSON `{ "url" }` or `{ "server", "username", "password" }`. It is decrypted
only for `/catalog` responses, partial updates, the connectivity test and the administrator's
recorded look at it (`docs/api.md` §5.4).

## 5. Synced documents (client-owned formats)

The server treats them as opaque JSON objects with a `schema` number. The Android app owns
the formats and the merge; the admin panel does not read them.

**Merging.** Each value carries `at`, the time of the edit on the device that made it,
corrected by the device's measured offset to `serverTime`. Two versions merge entry by
entry, newer `at` wins, and for equal `at` the value whose JSON text sorts later wins, so the
merge gives the same result in any order on any device. A device:
1. writes with `If-Match` of the revision it last saw;
2. on `412`, merges the `current` document from the response into its own and writes again
   (at most 3 times per sync);
3. applies the merged result locally only where it changes something, so newer local edits
   are never replaced by older server data.

**`settings`, schema 1**

```jsonc
{ "schema": 1,
  "lastChannel": { "at": …, "sourceId": "…", "key": "…", "name": "…", "number": 12 },  // or null
  "activeSource": { "at": …, "id": "…" } }                                              // or null
```

`lastChannel` is account-wide. A device that already has its own last channel resumes that
one at start-up without waiting for the network; the synced one is used by a device that has
none (a new device or a new source).

**`lineup:<sourceId>`, schema 1**

```jsonc
{ "schema": 1,
  "numbering": { "at": …, "numbers": { "<channel key>": 1, … } },   // or null: the playlist's own numbers
  "favorites": { "<channel key>": { "on": true, "at": … } },        // on: false is a removal
  "hidden":    { "<channel key>": { "on": true, "at": … } },
  "backups":   { "<channel key>": { "at": …, "list": [ { "entry": "<key>" }, { "address": "<url>" } ] } } }
```

Numbering merges as a whole (numbers must stay unique, so two partial numberings are never
mixed); favorites, hidden channels and each channel's backups merge per channel.

**Channel keys are hashed.** Every `<channel key>` and `<key>` above, and `lastChannel.key`,
is `base64url(SHA-256("zumros-key:" + key))` cut to 12 bytes (`SyncKeys`), because an M3U
channel's key is its stream address, which may carry the provider's token. A device maps a
hash back to a channel among the keys it knows. A backup `address` the user typed is the one
value synced as typed.

## 6. Source connectivity test

`POST /me/sources/{id}/test`, or its form for the administrator, is the only time the server
contacts a source, and only when somebody presses the button:
- M3U: `GET url` with `Range: bytes=0-4095`, reading at most 4 KiB; `ok` if the text,
  after an optional byte-order mark and whitespace, starts with `#EXTM3U`.
- Xtream: `GET server/player_api.php?username=…&password=…`, reading at most 64 KiB; `ok` if
  `user_info.auth` is `1`, `auth_failed` if it is `0`.
- 8-second timeout. Addresses whose host is `localhost`, an IP literal in a private, loopback,
  link-local or reserved range, or ends in `.local`/`.internal`/`.localhost` are refused
  (`blocked_address`) without a request.

Limits worth knowing: the request comes from Cloudflare's network, not from the TV, so a
provider that blocks data-centre addresses fails here while working at home; and an Xtream
provider that limits sign-in locations may see an extra location. The devices' own reports
(`health` in `AdminSource`) are the better signal of whether a source works.

## 7. Tests

`cd server && npm test` runs every route against a local D1 inside `workerd`, with the
migrations applied fresh for each test file. Required coverage, all with synthetic data
(`example.com`, `.invalid`):
- authentication: setup, prelogin (unknown users look identical), login for both clients,
  code login, invites and resets, logout, expiry;
- authorization: every `/admin/*` route refuses a `user`; a user cannot read another user's
  documents, devices or history; roles cannot be supplied by a client;
- source ownership: the catalog shows only the caller's enabled sources; every route answers
  `404` for another account's source; a source from before ownership moves to one owner;
- friends, rooms and a room's WebSocket (`social.test.ts`, `room-live.test.ts`);
- input validation for every write route;
- the administrator's access to another account: by role only, always with an audit entry,
  and nothing without one;
- secret exposure: no admin response but that recorded look, and no audit entry, event or error,
  contains a source URL, password, token, code or `authKey`;
- session revocation: revoked, disabled and expired devices get `401` at once;
- rate limits: each limit in `docs/api.md` §6 trips and recovers;
- the integration scenario in `docs/testing.md`.
