# ZUMROS TV API, version 1

The contract between the backend (`server/`), the admin panel (`admin/`) and the Android
app. The backend implements it; both clients use only what is written here. A change to
this file is a change to all three. Platform, storage and secrets: `docs/backend.md`.
Threat model and the reasons behind the security choices: `docs/security.md`.

## 1. Conventions

- **Base path.** Every route is under `/api/v1`. A breaking change gets `/api/v2`; v1 stays
  until no client uses it. Additive changes (a new optional field, a new route) stay in v1,
  so clients ignore fields they don't know.
- **JSON.** Request and response bodies are JSON objects (`Content-Type: application/json`).
  Field names are camelCase. A request body that is not a JSON object is `400 bad_request`.
  Unknown request fields are ignored.
- **Times** are integers: milliseconds since the Unix epoch, in fields ending in `At`.
  Responses that a client may use to correct its clock carry `serverTime`.
- **IDs** are server-generated UUID strings (v4).
- **Caching.** Every `/api/v1` response has `Cache-Control: no-store`.
- **Errors** have the HTTP status and this body:

  ```json
  { "error": { "code": "validation_failed", "message": "Readable English sentence.", "fields": { "name": "required" } } }
  ```

  `fields` is present only on `validation_failed`, mapping a request field (dotted path,
  for example `xtream.server`) to a reason: `required`, `too_long`, `too_short`, `invalid`,
  `not_allowed`.

  | Status | `code` | When |
  |---|---|---|
  | 400 | `bad_request` | Unparseable body, wrong type, unknown enum value where no field maps |
  | 400 | `validation_failed` | A field is missing or invalid |
  | 401 | `unauthorized` | No valid session (missing, unknown, revoked or expired token) |
  | 401 | `invalid_credentials` | Wrong username, password, code or bootstrap token |
  | 403 | `forbidden` | Signed in, but the role or the resource does not allow it |
  | 403 | `account_disabled` | The account is disabled (only after correct credentials) |
  | 404 | `not_found` | No such resource, or the caller may not know it exists |
  | 409 | `conflict` | State conflict; a more specific code is used where listed below |
  | 412 | `precondition_failed` | `If-Match` does not match the stored revision |
  | 413 | `payload_too_large` | Body over the route's limit |
  | 428 | `precondition_required` | A document write without `If-Match` / `If-None-Match` |
  | 429 | `rate_limited` | Too many requests; `Retry-After` (seconds) says when to retry |
  | 500 | `internal` | Anything unexpected; the message never includes internals |
  | 503 | `setup_disabled` | First-run setup is not configured on this deployment |

- **Body size.** 64 KiB unless a route says otherwise (`413 payload_too_large`).

## 2. Authentication

### 2.1 Passwords never reach the server

The server stores no password and does no slow hashing: the client stretches the password
and sends only the result (reasons in `docs/security.md` §3).

1. The client asks for the user's KDF parameters (`POST /auth/prelogin`).
2. It computes `authKey = PBKDF2-HMAC-SHA256(password UTF-8, salt bytes, iterations, 32 bytes)`
   and sends it base64-encoded (standard alphabet, with padding).
3. The server stores `HMAC-SHA256(pepper, authKey bytes)` and compares in constant time.

When a client sets a password (setup, invite, password change) it generates a random
16-byte salt itself and sends a `PasswordSetup`:

```json
{ "salt": "<base64, 16 bytes>", "iterations": 600000, "authKey": "<base64, 32 bytes>" }
```

The server rejects `iterations` below 600 000 or above 10 000 000, a salt that is not 16
bytes and an `authKey` that is not 32 bytes (`validation_failed`). Clients must use
exactly 600 000 today; the stored value is per user, so it can be raised later.

Password rules (checked by clients before deriving; the server cannot see the password):
at least 10 characters, at most 128.

### 2.2 Sessions and devices

Every signed-in client is a **device**: an Android TV, an Android phone, or one admin-panel
browser session. One device holds one session token.

- **Android** sends `Authorization: Bearer <token>`. Tokens look like `zt1_` + 43
  base64url characters (32 random bytes). The server stores only their SHA-256.
  They do not expire by age; a device unused for 180 days is expired.
- **Admin panel** gets the token in a cookie and never sees it:
  `__Host-zumros_session=<token>; Path=/; HttpOnly; Secure; SameSite=Strict; Max-Age=43200`.
  A panel session expires 12 hours after sign-in. Every cookie-authenticated request other
  than `GET`/`HEAD` must send `X-Zumros-Csrf: 1`, and when it carries `Origin`, that must be
  the deployment's own origin; otherwise `403 forbidden`.
- Revoking a device (by its owner or by the admin), disabling its user, or the user
  accepting a password reset does not delete the device row; its token stops working at
  once (`401 unauthorized`) and the row shows `revokedAt`.

An Android client that gets `401 unauthorized` from any route except the sign-in routes has
been signed out: it deletes its token, cached catalog and any source credentials, stops
playback and shows the sign-in screen.

### 2.3 Objects

```jsonc
// User
{ "id": "…", "username": "yigit", "displayName": "Yiğit", "role": "admin",   // "admin" | "user"
  "disabled": false, "hasPassword": true, "createdAt": 1765300000000 }

// Device
{ "id": "…", "userId": "…", "name": "MITV-AXTU0", "platform": "android-tv", // "android-tv" | "android-phone" | "web"
  "appVersion": "0.2.0", "createdAt": 1765300000000, "lastSeenAt": 1765300000000,
  "revokedAt": null, "current": true }

// Session
{ "user": User, "device": Device, "serverTime": 1765300000000 }

// DeviceInfo (sent by clients when signing in)
{ "name": "MITV-AXTU0", "platform": "android-tv", "appVersion": "0.2.0" }
```

`username`: 3–32 characters of `a-z 0-9 . _ -`, stored and compared lowercase.
`displayName`: 1–60 characters, no control characters. `DeviceInfo.name`: 1–60 characters.

### 2.4 Routes

**`GET /health`** (no auth) → `200 { "ok": true, "apiVersion": 1, "serverTime": … }`.

**`GET /setup`** (no auth) → `200 { "setupRequired": true }` when no user exists yet.

**`POST /setup`** (no auth) creates the first account, an admin. Body:
`{ "bootstrapToken", "username", "displayName", "password": PasswordSetup }` →
`201 { "user": User }`. `503 setup_disabled` when the `BOOTSTRAP_TOKEN` secret is unset or
shorter than 32 characters; `409 setup_complete` when any user exists;
`401 invalid_credentials` for a wrong token. Rate limit: 5 per hour per IP.

**`POST /auth/prelogin`** (no auth) `{ "username" }` →
`200 { "kdf": { "algorithm": "PBKDF2-HMAC-SHA256", "iterations": 600000, "salt": "<base64>" } }`.
For an unknown username, or one without a password yet, the answer looks the same: a salt
derived from the username with the pepper, and the default iterations. Rate limit: 30 per
15 minutes per IP.

**`POST /auth/login`** (no auth)
`{ "username", "authKey", "client": "android" | "web", "device": DeviceInfo }`.
- `client: "android"` → `200 { "token": "zt1_…", "session": Session }`.
- `client: "web"` → `200 { "session": Session }` and the session cookie, for every account;
  only the role opens the administration (§5). `device.platform` is forced to `web`.
- `401 invalid_credentials` for an unknown user, no password yet, or a wrong key.
- `403 account_disabled` when the credentials are right but the user is disabled.
- Rate limit, counting failures only: 10 per 15 minutes per IP and 5 per 15 minutes per
  username. When exceeded, `429` even for a correct key.

**`POST /auth/code-login`** (no auth)
`{ "code", "client": "android" | "web", "device": DeviceInfo }` → the same `200` as
`/auth/login` for that client: a token for the app; for a page the session cookie, with no
token in the body. The code is a one-time **sign-in code** (§2.5); it is consumed on success.
`401 invalid_credentials` for an unknown, used or expired code. When somebody else made the
code, the audit entry names them. Rate limit: 10 attempts per 15 minutes per IP.

**`POST /auth/accept-invite`** (no auth) `{ "code", "password": PasswordSetup }` →
`200 { "username": "zumra" }`. Sets the user's password from a one-time **invite code**
(§2.5), which also serves as a password reset. It signs nobody in. When the user already had
a password (a reset), all of the user's devices are revoked. `401 invalid_credentials` for
an unknown, used or expired code; `403 account_disabled`. Rate limit: 10 per 15 minutes per IP.

**`POST /auth/logout`** (auth) → `204`. Revokes the calling device. For the panel, also
clears the cookie.

**`GET /me`** (auth) → `200 Session`.

**`POST /me/password`** (auth) `{ "currentAuthKey", "password": PasswordSetup }` → `204`.
`currentAuthKey` is derived with the user's current KDF parameters (from `/auth/prelogin`).
`401 invalid_credentials` when it is wrong (counts as a login failure for rate limiting).
Other devices of the user stay signed in.

**`POST /me/signin-codes`** (auth) → `201 { "code": "7KQ4-MZ2P", "expiresAt": … }`: a
sign-in code for the caller's own account, so a phone can sign in a TV.

**`GET /me/devices`** (auth) → `200 { "devices": [Device] }`, the caller's devices, newest
first, revoked ones included.

**`POST /me/devices/{id}/revoke`** (auth) → `204`. Only the caller's own devices
(`404 not_found` otherwise). Revoking the calling device is allowed (same as logout).

### 2.4.1 Pairing a TV

The release build signs in only this way: nothing is typed on the TV (`docs/brand.md` §3).
It is close to the OAuth device flow (RFC 8628), with one difference: the TV proves each
claim with a secret of its own, so a code that is seen or guessed signs nothing in.

1. The TV makes 32 random bytes, its **pairing secret**, and keeps them only in memory.
2. **`POST /pairing`** (no auth) `{ "secret": base64 (32 bytes), "client": "android",
   "device": DeviceInfo }` → `201 { "pairing": { "id": uuid, "code": "7KQ4-MZ2P",
   "expiresAt": …, "interval": 5 } }`. The server stores the SHA-256 of the secret and a
   keyed hash of the code, never either in clear. At most 20 pairings wait at once
   (`429 too_many_pairings`). Rate limit: 10 per 15 minutes per IP.
3. The TV shows the code. The admin types it in the panel (Cihazlar → TV eşleştir) and picks
   the account: **`POST /admin/pairings`** (admin) `{ "code", "userId" }` →
   `200 { "device": { "name", "platform" }, "user": { "id", "username", "displayName" } }`.
   `404 pairing_not_found` for a code no TV is waiting with (unknown, expired or already
   approved), `404 not_found` for an unknown user, `409 account_disabled`. Rate limit:
   20 per 15 minutes per admin. Audited as `pairing.approve`.
4. Every `interval` seconds while its screen is up, and for at most 15 minutes, the TV asks
   **`POST /pairing/{id}/claim`** (no auth) `{ "secret" }`:
   - `200 { "status": "pending" }` until the admin approves;
   - `200 { "status": "approved", "token", "session": Session }` once: the pairing is
     deleted as it is claimed, so it signs in one device; audited as `auth.pairing_login`;
   - `410 pairing_expired` for an unknown id, a wrong secret or an expired pairing, alike;
   - `403 account_disabled` when the account was disabled after the approval.

   Rate limit: 400 per 15 minutes per IP.

The device then holds an ordinary device token: listed in the panel and revocable there like
any other (§2.2). Pairings expire 15 minutes after they are made, approved or not.

### 2.5 Codes

Invite codes and sign-in codes are 8 characters from `ABCDEFGHJKMNPQRSTVWXYZ23456789`,
shown as `XXXX-XXXX`. Input is accepted in any case, with or without the dash or spaces.
The server stores only their SHA-256.

| | Invite code | Sign-in code |
|---|---|---|
| Made by | the admin, for a user (`/admin/users`, `/admin/users/{id}/invite`) | the admin for any user, or a signed-in user for themselves |
| Valid for | 7 days | 10 minutes |
| Used with | `/auth/accept-invite`, to set a password | `/auth/code-login`, to sign in a device or a browser |
| Uses | one; a new invite for the same user replaces the previous one | one |

## 3. Catalog: what a device may play

**`GET /catalog`** (auth) → `200` with `ETag: W/"c<revision>"`:

```jsonc
{
  "revision": "c42",
  "serverTime": 1765300000000,
  "sources": [
    { "id": "…", "name": "Home playlist", "kind": "m3u", "position": 0, "version": 3,
      "updatedAt": 1765300000000, "m3u": { "url": "https://example.com/list.m3u8" } },
    { "id": "…", "name": "Provider", "kind": "xtream", "position": 1, "version": 1,
      "updatedAt": 1765300000000,
      "xtream": { "server": "http://example.com:8080", "username": "demo", "password": "demo" } }
  ]
}
```

- Only **enabled** sources the caller **owns** (§4.4), and those from before ownership that
  are still shared with the caller (§5.4), ordered by `position`, then name.
- This is the only route that returns source addresses and credentials, and only to a
  signed-in device of a user with access. Clients keep them only in encrypted storage.
- `If-None-Match` with the current ETag → `304` with no body.
- `revision` changes whenever any source, its owner or any user's state changes, so
  a device polls one cheap request at start-up and on resume.
- `version` of a source changes when its address, credentials or kind change, or when the
  admin asks devices to reload it (`/admin/sources/{id}/refresh`). A device that has the
  source's playlist cached downloads it again when `version` differs from the one it cached.
- A source that disappears from the list (disabled, deleted, access removed) must stop
  playing on the device at its next sync, and the device deletes its cached copy.

## 4. The user's own data

### 4.1 Synced documents

Two kinds of per-user documents are stored by the server as opaque JSON objects. The
client owns their content and merges conflicting versions itself (`docs/backend.md` §5 for
the Android merge rules); the server only enforces revisions, ownership and size.

| Route | Holds | Max body |
|---|---|---|
| `/me/settings` | One document: last watched channel, active source, app preferences | 64 KiB |
| `/me/lineups/{sourceId}` | One per source: custom numbers and order, favorites, hidden channels, linked backups | 1 000 000 bytes |

Both work the same way:

- **`GET`** → `200 { "rev": 7, "updatedAt": …, "doc": { … } }` with `ETag: "7"`, or
  `404 not_found` when the user has none yet. With `If-None-Match: "7"` and no change → `304`.
- **`PUT`** with body `{ "doc": { … } }` and exactly one of:
  - `If-None-Match: *` to create: `412 precondition_failed` if one exists;
  - `If-Match: "7"` to replace revision 7: `412 precondition_failed` if the stored revision
    is another one.

  Success → `200 { "rev": 8, "updatedAt": … }` with `ETag: "8"`. A `412` body also carries
  the stored document: `{ "error": …, "current": { "rev", "updatedAt", "doc" } }`, so the
  client can merge and retry without another `GET`. Neither header → `428`.
- `doc` must be a JSON object whose `schema` field is a positive integer.
- `/me/lineups/{sourceId}` answers `404 not_found` for a source the caller has no access to
  or that does not exist. A source's lineups are deleted with it.

### 4.2 Playback history

**`POST /me/history`** (auth) `{ "entries": [HistoryEntry] }`, 1–50 entries → `204`.

```json
{ "sourceId": "…", "channelKey": "…", "channelName": "…", "startedAt": 1765300000000, "watchedSeconds": 1800 }
```

`channelKey` ≤ 512 characters, `channelName` ≤ 200, `watchedSeconds` 0–86 400.
`startedAt` must not be more than 5 minutes in the future. The server keeps each user's
newest 500 entries. The server stores `channelKey` as sent; the Android app sends the hash
of the channel key that lineup documents use (`docs/backend.md` §5), never a stream address.

**`GET /me/history?limit=50`** (auth) → `200 { "entries": [HistoryEntry + { "deviceId" }] }`,
newest first, `limit` 1–200. History is private to its user: the admin routes never show
another user's history.

### 4.3 Device reports

**`POST /me/reports`** (auth) `{ "events": [DeviceEvent] }`, 1–50 events → `204`.

```jsonc
{ "at": 1765300000000,
  "kind": "playback_error",   // "playback_error" | "playlist_error" | "playlist_loaded"
  "sourceId": "…",            // optional
  "channelKey": "…",          // optional, ≤ 512; the app sends the key's hash, as in §4.2
  "code": "network_timeout",  // optional, ≤ 64, [a-z0-9_.-]
  "detail": "…",              // optional, ≤ 200
  "stats": { "channels": 1200, "categories": 30, "skipped": 2, "truncated": false } } // playlist_loaded only
```

The server replaces anything that looks like a URL in `detail` (`\b[a-z][a-z0-9+.-]*://\S+`)
with `<url>` before storing. Clients must never put addresses, tokens or credentials in any
field. The server keeps the newest 2 000 events in total.

### 4.4 The account's own sources

Every account adds its own sources, and these routes reach only the caller's: another
account's source answers the same `404` as an unknown id, to the administrator too. The
administrator opens another account's sources with §5.4's routes, where every access is
recorded; no other account can.

- **`GET /me/sources`** → `{ "sources": [Source], "shared": [{ "id", "name", "enabled" }] }`.
  `Source` is §5.4's `AdminSource` without `accessUserIds`; no answer holds an address or a
  password. `shared` lists the sources from before ownership this account may still use.
- **`POST /me/sources`** `{ "name", "kind", "m3u"?, "xtream"?, "enabled"? }` →
  `201 { "source" }`. The owner is the caller: `ownerId` or `accessUserIds` in a body is
  `validation_failed`. At most 10 (`409 source_limit_reached`). `409 source_in_use` when the
  same provider account is another account's, or one from before ownership: it is never
  copied or entered twice.
- **`GET`, `PATCH`, `DELETE /me/sources/{id}`**, **`POST /me/sources/{id}/refresh`** and
  **`/test`** work as their §5.4 forms did for the administrator, with the same validation.

### 4.5 Friends and rooms (Watch Party)

A friend is made with a code and a yes from both sides; a private room is entered only by an
invitation of its owner, who must be a friend. Strangers, unknown ids and closed rooms all
answer `404`.

| Route | Does |
|---|---|
| `GET /friends` | `{ "friends", "incoming", "outgoing" }`, each a list of people |
| `POST`, `DELETE /friends/code` | `201 { "code", "expiresAt" }`, valid 24 hours; a new one replaces it |
| `POST /friends/requests` `{ "code" }` | Asks the code's owner. `404 invalid_friend_code`, `409 already_friends`, `friend_request_pending`, `friend_request_limit` |
| `POST /friends/{userId}/accept`, `/decline`, `DELETE /friends/{userId}` | Answers a request, ends a friendship |
| `GET /rooms` | `{ "room": Room or null, "invites": [{ "roomId", "from", "at" }] }` |
| `POST /rooms` `{ "name", "controlMode"? }` | `201 { "room" }`, open for 12 hours. `controlMode` says who changes the channel: `owner` (default) or `members`. `409 already_in_room` |
| `GET /rooms/{id}`; `PATCH` `{ "name"?, "controlMode"? }`; `POST /rooms/{id}/close` | Members read it; its owner changes and closes it |
| `POST /rooms/{id}/invites` `{ "userId" }`, `DELETE …/invites/{userId}` | The owner invites a friend or takes it back; the invited person declines. `409 already_invited`, `room_full` (8 seats, invitations count) |
| `POST /rooms/{id}/join`, `/leave`; `DELETE …/members/{userId}` | Takes the seat, gives it up; the owner removes a member |
| `POST /rooms/{id}/live-ticket` | `201 { "ticket", "expiresAt" }`: a page's way into the WebSocket, valid 30 seconds |
| `GET /rooms/{id}/live` | The room's WebSocket: the app with its token, a page with a ticket |

```jsonc
// Room: no source, address or credential, only what a channel is called
{ "id", "name", "ownerId", "controlMode", "expiresAt", "channel": { "name", "tvgId"? } | null, "rev", "channelBy",
  "members": [{ "userId", "name", "role", "online"? }], "invited"?: [...] }   // invited: to the owner only
// A client sends
{ "type": "chat", "text", "clientMsgId" }   { "type": "reaction", "emoji" }   { "type": "channel", "name", "tvgId"?, "ifRev"? }
// The room sends
{ "type": "hello", "you", "serverTime", "room", "messages" }   { "type": "room", "room" }   { "type": "chat", "id", "userId", "text", "at", "clientMsgId" }
{ "type": "reaction", "userId", "emoji", "at" }   { "type": "channel", "channel", "rev", "userId", "at" }   { "type": "error", "code", "fields"?, "clientMsgId"? }
```

- A page offers two subprotocols, `zumros.room.v1` and its ticket, from its own origin; the
  answer names the first. The cookie opens no WebSocket: any site's request would carry it,
  and Safari can leave it out.
- `ifRev` changes the channel only while the room's `rev` is still that one; otherwise the
  sender gets the room as it is now and the error `room_state_changed`.
- Text that looks like an address, a password or a token is refused (`not_allowed`), and so
  is a long number in a channel's name; a message with an unknown key is refused whole.
- Close codes: `4401` the session ended, `4404` not a member, `4408` replaced by a newer
  connection (a person has three; the same device's own older ones go first), `4409` the room is over, `4429` too many messages. A client does not come back
  after the first two and the fourth.
- The room keeps its last 100 messages while it is open and forgets them when it ends; a
  member sees those since joining.

### 4.6 Word of something new

`GET /me/live` is the account's own WebSocket. The app keeps it open while it is on a TV's
screen, so that an invitation shows the moment it is made, with nothing pressed. It never says
what is new, only that something is; the app then asks `GET /rooms` and `GET /friends`.

```jsonc
{ "type": "hello" }     // once, on opening: whatever came before has to be asked for
{ "type": "changed" }   // the two routes have a new answer
```

| What happened | Who is told |
|---|---|
| An invitation is made | The invited person |
| It is declined or taken back | Both |
| A room is opened, entered or left | That person's other devices |
| A room is closed | Its members and whoever was invited |
| A member is removed | That person |
| A friend is asked for, accepted or removed | Both |
| A request is declined | The other devices of whoever declined it |

- The device that did it is never told. Nobody is told when a room reaches its 12 hours or the
  administrator disables its owner: the next question shows it.
- It takes the app's token; the cookie gets `403`, and a request that is no WebSocket `426`. A
  page asks every 20 seconds instead, while it is in view.
- Close codes: `4401` the session ended, `4408` replaced, by the same device's newer connection
  or, for the oldest, by a ninth device. `ping` is answered with `pong`; anything else closes it.
- A word may be lost with a connection, so the app asks again after each `hello`, and as before
  this route existed: at a start, on opening Watch Party, and at most once a minute as the viewer
  changes channel or opens the channel panel. A server without the route answers `404`.

## 5. Administration

Every `/admin/*` route requires a signed-in **admin**; others get `403 forbidden`. The role
comes from the server's own user record on every request, never from the client.

### 5.1 Dashboard

**`GET /admin/dashboard`** →

```jsonc
{ "users": { "total": 2, "disabled": 0 },
  "devices": { "active": 3, "revoked": 1 },
  "sources": { "enabled": 2, "disabled": 1 },
  "lastCatalogChangeAt": …, "lastDeviceSeenAt": …,
  "recentErrors": [AdminEvent],   // newest 10 playback_error / playlist_error
  "recentAudit": [AuditEntry],    // newest 10
  "serverTime": … }
```

### 5.2 Users

`MAX_USERS` (10 in `wrangler.toml`; 2 when it is not set) caps the number of accounts.

- **`GET /admin/users`** → `{ "users": [User + { "activeDevices": 2 }] }`.
- **`POST /admin/users`** `{ "username", "displayName", "role" }` →
  `201 { "user": User, "invite": { "code", "expiresAt" } }`. `409 user_limit_reached`,
  `409 username_taken`. A new user has no source: everyone adds their own (§4.4).
- **`PATCH /admin/users/{id}`** `{ "displayName"?, "role"?, "disabled"? }` → `{ "user": User }`.
  Disabling revokes all the user's devices. An admin cannot disable or demote themselves
  (`409 cannot_modify_self`). No route deletes a user.
- **`POST /admin/users/{id}/invite`** → `201 { "invite": { "code", "expiresAt" } }`, a new
  invite (or password-reset) code; the previous unused one stops working.
- **`POST /admin/users/{id}/signin-codes`** → `201 { "code", "expiresAt" }`.
- **`POST /admin/users/{id}/revoke-devices`** → `{ "revoked": 2 }`.

### 5.3 Devices

- **`GET /admin/devices?includeRevoked=true`** → `{ "devices": [Device + { "username" }] }`,
  newest activity first. `current` is true for the admin's own calling session.
- **`POST /admin/devices/{id}/revoke`** → `204`.

### 5.4 Sources

**Another account's sources.** The administrator may open any account's sources when needed
(the owner's decision of 2026-12-27), one account at a time and never without a record:

- **`GET`, `POST /admin/users/{userId}/sources`**, **`GET`, `PATCH`, `DELETE
  /admin/users/{userId}/sources/{id}`**, and **`POST …/{id}/refresh`** and **`/test`** are §4.4's
  routes for that account: the same bodies, answers, validation and limits. The source stays
  that account's, and only its devices get it. `404 not_found` for an unknown account, or for a
  source that belongs to another one.
- **`POST /admin/users/{userId}/sources/{id}/reveal`** → `{ "m3u": { "url" } }` or
  `{ "xtream": { "server", "username", "password" } }`: the stored address and credentials, the
  only answer to a browser that holds them. Rate limit: 20 per hour per administrator.
- Each of these requests writes an audit entry (§5.5) that names the account, reading included:
  `source.view` for the list and for one source, `source.reveal`, and the change's own action.
  The entry is written first or in the change's own transaction, so an access that cannot be
  recorded shows and changes nothing. It holds the source's name and which fields changed,
  never an address or a credential.
- Nothing copies a source to another account or lets two accounts share one, and the
  administrator's own catalog (§3) still holds only the administrator's own sources.

**Sources from before ownership** (migration `0003_source_owner.sql`) keep working for whoever
used them until they get an owner; until then they can only be handed over:

- **`GET /admin/sources`** → `{ "sources": [AdminSource], "owned": [{ "userId", "total", "enabled" }] }`:
  the sources without an owner, and how many own sources each account has.
- **`POST /admin/sources/{id}/owner`** `{ "ownerId" }` → `{ "moved": 1 }`: gives the source, and
  others of the same provider account, to one of the accounts that use it, and ends the
  others' access. One that no account uses goes only to the administrator who asks. Nothing is
  copied. `409 own_source_missing` with `userIds` while another enabled account that uses it
  has no enabled source of its own, so nobody loses their channels. Two old sources that the
  same two accounts share can therefore be divided only once one of them has added another.

```jsonc
// AdminSource
{ "id": "…", "name": "Provider", "kind": "xtream", "enabled": true, "position": 1,
  "version": 4, "createdAt": …, "updatedAt": …, "refreshRequestedAt": null,
  "display": { "host": "example.com:8080", "username": "de•••" },   // m3u: { "host" } only
  "accessUserIds": ["…", "…"],
  "health": { "lastLoadedAt": …, "channels": 1200, "categories": 30, "skipped": 2, "truncated": false,
              "lastErrorAt": …, "lastErrorCode": "http_403", "reports": 14 },   // null before any report
  "lastTest": { "at": …, "outcome": "ok", "httpStatus": 200, "latencyMs": 412 } } // null before any test
```

`display.username` keeps the first two characters and masks the rest; nothing of the
password or of an M3U URL's path or query is ever shown.

How `/me/sources` (§4.4), and the administrator's routes for an account, change, reload and test
a source:

- `PATCH` takes `{ "name"?, "enabled"?, "position"?, "m3u"?: { "url" }, "xtream"?: { "server"?, "username"?, "password"? } }`.
  Omitted credential fields keep their stored values, except with a new server, which needs
  them typed again; `kind` cannot change (delete and add instead). `409 conflict` when
  another edit changed the address or a credential meanwhile.
- `refresh` increments `version`, so the owner's devices download the playlist again at their
  next sync.
- `test` → `{ "result": { "at", "outcome", "httpStatus"?, "latencyMs", "detail"? } }`.
  The server itself contacts the source once (`docs/backend.md` §6): an M3U source must answer
  with `#EXTM3U` in its first 4 KiB; an Xtream source must answer
  `player_api.php?username=…&password=…` with `user_info.auth = 1`. `outcome` is one of
  `ok`, `auth_failed`, `http_error`, `unreachable`, `timeout`, `invalid_content`,
  `blocked_address`. Rate limit: 10 per 10 minutes per caller.

Validation:
- `name`: 1–80 characters, no control characters.
- `m3u.url`: an absolute `http` or `https` URL with a host, ≤ 2 048 characters.
- `xtream.server`: an `http` or `https` URL with a host, optional port and optional path,
  no query, fragment or user info, ≤ 512 characters; stored without a trailing `/`.
- `xtream.username`, `xtream.password`: 1–128 characters, no control characters, no `/`.
- `position`: 0–9 999.

### 5.5 Diagnostics and audit

- **`GET /admin/diagnostics?userId=&kind=&sourceId=&before=&limit=50`** →
  `{ "events": [AdminEvent], "nextBefore": "…" | null }`.
  `AdminEvent` = `DeviceEvent` + `{ "id", "deviceId", "deviceName", "userId", "username", "sourceName"? }`.
  With `userId`, one account's reports in full; on another account it is an access, recorded as
  `diagnostics.view`, and an unknown account is `404`. Without it, of a source that belongs to
  someone else only that something loaded or failed and its `code`: no `sourceId`,
  `sourceName`, `channelKey`, `detail` or `stats`. The dashboard's errors follow the same rule.
- **`GET /admin/audit?userId=&before=&limit=50`** → `{ "entries": [AuditEntry], "nextBefore": … }`.
  With `userId`, only the accesses to that account.

```jsonc
// AuditEntry
{ "id": "…", "at": …, "actor": { "userId": "…", "username": "yigit", "deviceId": "…" },  // null for anonymous events
  "action": "source.create", "targetType": "source", "targetId": "…",
  "account": { "userId": "…", "username": "zumra" },  // the other account an administrator acted on; else null
  "detail": { "name": "Provider" } }
```

Audited actions: `setup.complete`, `auth.login`, `auth.login_failed`, `auth.code_login`,
`auth.pairing_login`, `auth.logout`, `pairing.approve`, `invite.create`, `invite.accept`,
`signin_code.create`, `user.create`, `user.update`, `user.revoke_devices`, `device.revoke`,
`source.view`, `source.reveal`, `source.create`, `source.update`, `source.delete`,
`source.owner`, `source.refresh`, `source.test`, `diagnostics.view`, `password.change`, and
`database.restore`, which the deploy script writes (`docs/operations.md` §5).
`detail` never holds a password, key, token, code, address or credential.

`account` is filled for whatever the administrator does to another account: opening its sources
or reports, a sign-in code, an invite or password reset, an approved TV, a revoked device, a
changed user. The server keeps the newest 5 000 of these entries and, apart from them, the
newest 5 000 of all others, so no number of failed sign-ins pushes an access out of the log.
The lists over all accounts (`/admin/users`, `/admin/devices`, the dashboard) are not recorded.

## 6. Limits summary

| What | Limit |
|---|---|
| Accounts | `MAX_USERS`: 10 in `wrangler.toml`, 2 when not set |
| `/auth/prelogin` | 30 / 15 min / IP |
| `/auth/login` failures | 10 / 15 min / IP, 5 / 15 min / username |
| `/auth/code-login`, `/auth/accept-invite` | 10 / 15 min / IP |
| `POST /pairing` | 10 / 15 min / IP; at most 20 pairings waiting |
| `POST /pairing/{id}/claim` | 400 / 15 min / IP |
| `POST /admin/pairings` | 20 / 15 min / admin |
| `/setup` | 5 / hour / IP |
| `/me/sources/{id}/test` and the administrator's form of it | 10 / 10 min / caller |
| `/admin/users/{userId}/sources/{id}/reveal` | 20 / hour / admin |
| `POST /friends/code` | 10 / hour / user |
| `POST /friends/requests` | 10 / 15 min / user, 30 / 15 min / IP |
| `POST /rooms`; `/rooms/{id}/live-ticket` and `/live` together | 20 / hour / user; 120 / 10 min / device |
| `/me/live` | 60 / 10 min / device |
| In a room, per person | 20 messages and 10 reactions / 10 s, 20 channel changes / min, 2 KiB a message |
| `/me/history`, `/me/reports` | 60 / 10 min / device |
| Other authenticated writes | 300 / 10 min / device |
| Default body | 64 KiB |
| Lineup document | 1 000 000 bytes |
