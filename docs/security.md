# ZUMROS TV security

This is how the private ecosystem protects accounts, sources and devices: the Android app,
the backend (`server/`, `docs/backend.md`) and the admin panel (`admin/`). The API contract
is `docs/api.md`. Day-to-day procedures, including rotating secrets, are in
`docs/operations.md`.

Status: reviewed against the code on 2026-12-09. Automated tests cover the rules marked
**(tested)**. Nothing here has been checked on a deployed Worker or on the Mi Stick.

## 1. What is protected, and from whom

| Asset | Why it matters |
|---|---|
| Source addresses and Xtream credentials | They are the provider's credentials; leaked, they can be used elsewhere or get the subscription blocked |
| Account passwords | They open the service |
| Device session tokens | Each one acts as its user until revoked |
| The administrator role | It controls sources, users and devices |
| Viewing data (history, favorites, last channel) and room chat | Private to each user; no page or route shows them to the administrator |
| The record of the administrator's accesses | It is how an account's owner can know what was opened |

Threats considered:
- **Anyone on the internet** who finds the Worker's address: guessing passwords, probing
  for usernames, calling admin routes, abusing the source test to reach internal hosts.
- **A lost, sold or borrowed device**: it holds a session token and cached playlists.
- **The normal user's account** calling administrative operations, by mistake or not.
- **Someone with the APK**: it must contain no secret.
- **A malicious web page** open in the administrator's browser: cross-site requests
  against the panel.
- **Mistakes in the repository**: a committed secret, a real playlist in a fixture.

Out of scope: a compromised Cloudflare account, a rooted device with the user's own
consent, and the streaming provider's own security.

## 2. Accounts and roles

- **No public registration.** The first account, the administrator, is created once with
  `POST /setup` and the `BOOTSTRAP_TOKEN` secret; `/setup` refuses once any user exists
  **(tested)**. Every other account is created by the administrator and gets its password
  through a one-time invite code that expires after 7 days **(tested)**.
- **At most `MAX_USERS` accounts** (10 in `wrangler.toml`; 2 when it is not set) **(tested)**.
- **Roles come only from the database.** Every request loads the caller's user row and
  role on the server; a role or user id in a request body or header is ignored. Every
  `/admin/*` route refuses a `user` with `403` **(tested: every admin route, in
  `server/test/admin-authz.test.ts`, and steps 6 of the scenario in
  `LiveServerScenarioTest`)**.
- Every account may sign in on the web, for its own sources and Watch Party. The pages for
  administration open for the administrator only, and the server refuses their routes to
  everyone else **(tested)**. The Android app has no administrative function at all.
- Disabling a user ends every session of that user at once **(tested)**.

## 3. Passwords

- The password never leaves the device or browser. The client derives
  `authKey = PBKDF2-HMAC-SHA256(password, salt, 600 000 iterations, 32 bytes)` and sends
  that (`docs/api.md` §2.1). The server stores `HMAC-SHA256(PEPPER, authKey)`, so a copy of
  the database alone does not allow an offline guess without `PEPPER`.
- The server accepts 600 000 to 10 000 000 iterations and a 16-byte salt chosen by the
  client, so iterations can be raised later without a server change.
- **No username probing:** `/auth/prelogin` answers an unknown username with a salt derived
  from the username and `PEPPER`, the same shape as a real one **(tested)**, and login
  failures look the same for an unknown user, a user without a password and a wrong
  password **(tested)**.
- **Rate limits** (`docs/api.md` §6): login failures 10 per 15 minutes per IP and 5 per
  username; prelogin, code login, invites and setup are limited too **(tested)**. Locked
  out: wait 15 minutes; nothing is permanent.
- **Not implemented:** two-factor sign-in, and a minimum password length on the server
  (the server never sees the password; the panel's forms ask for at least 10 characters).

## 4. Sessions and devices

- Every signed-in phone, TV or panel browser is a **device** with its own token:
  `zt1_` + 32 random bytes. The server stores only the token's SHA-256 **(tested)**.
- **Revocation is immediate.** Revoking a device (by its user or the administrator),
  disabling its user, or a password reset makes the token fail with `401` on the next
  request **(tested; step 11 of the scenario)**.
- A device that gets `401` deletes everything of the account it holds: the encrypted
  account file, the cached playlists, the account's lineup files and its sync state, then
  shows the sign-in screen **(tested: `MainViewModelAccountTest`, `AccountRepositoryTest`,
  and on a live Worker in `LiveServerScenarioTest`)**.
- Android tokens do not expire by age; a device unused for 180 days is expired. Panel
  sessions end 12 hours after sign-in.
- **No device limit** (owner decision). Every device is listed in the panel with its name,
  platform, app version and last use, and can be revoked there.
- **Sign-in codes** let a TV sign in without typing a password: a signed-in device or the
  administrator creates an 8-character code that works once and expires after 10 minutes
  **(tested)**. Whoever sees the code in that window can use it; create it only when the
  other device is in front of you.
- **Pairing** signs in the release build without anything typed on the TV (`docs/api.md`
  §2.4.1). The APK holds no password, token or admin secret: only the server address. The
  TV makes a 32-byte secret in memory and the server keeps its SHA-256; the code it shows
  is approved by the administrator in the panel, for an account he picks. Only the device
  holding the secret can claim the approval, once; the code alone signs nothing in.
  Codes expire after 15 minutes, at most 20 wait at once, every route is rate limited, and
  approvals and claims are audited **(tested: `server/test/pairing.test.ts`,
  `AccountRepositoryTest`, `MainViewModelAccountTest`)**.
  - Accepted risk: someone who sees the code on the TV's screen could race to approve it
    only with the administrator's panel session; approving the wrong TV is visible at once
    in Devices and is revoked there.
  - The TV asks for the approval every 5 seconds, only while its pairing screen is on
    screen and for at most 15 minutes: the one repeated request in the app, at the owner's
    request.

## 5. The admin panel

- The panel is served by the same Worker as the API: one origin, no CORS.
- Its session is a cookie the page cannot read:
  `__Host-zumros_session; Path=/; HttpOnly; Secure; SameSite=Strict`.
- **Cross-site requests:** every cookie-authenticated write must send
  `X-Zumros-Csrf: 1`, which a cross-site form cannot, and an `Origin`, when present, must be
  the panel's own **(tested)**.
- Security headers on the panel: a Content-Security-Policy allowing only the panel's own
  scripts, styles and connections, `frame-ancestors 'none'` and `X-Frame-Options: DENY`,
  `nosniff`, `Referrer-Policy: no-referrer`, HSTS, and a Permissions-Policy that turns off
  camera, microphone and location. API responses carry `default-src 'none'`.
- The panel receives a stored source address or credential in one place only: when the
  administrator asks to see it (§6). It is not kept once the page is left.

## 6. Sources

- **A source belongs to one account.** Every account adds its own; listing, reading,
  changing, testing and deleting check the owner on every request, and to every other account
  the source is an unknown one, `404` **(tested: `server/test/ownership.test.ts`)**. Nothing is
  shared by default, copied or passed on.
- **The administrator may open any account and its sources**, stored address and credentials
  included, when needed: the owner's decision of 2026-12-27. Only the role opens it, read from
  the server's own record on every request; a normal account gets `403` on every such route.
  Every access is in the audit trail (§9), reading included, and one that cannot be recorded
  shows and changes nothing **(tested: `server/test/admin-access.test.ts`,
  `admin-authz.test.ts`)**. The account's own page says so to its owner. The administrator's
  devices still get only the administrator's own sources.
- **Sources from before ownership** keep working for the accounts that used them. The
  administrator gives each to one of those accounts; the server refuses while another
  account would be left without a source of its own **(tested)**.
- **No provider account twice:** a keyed fingerprint of its host and credentials, never the
  values, refuses a source another account already holds **(tested)**.
- **Encrypted at rest:** a source's address and credentials are stored as AES-256-GCM
  ciphertext with `SOURCE_KEY`, a fresh 12-byte IV per write, and the source's id as
  additional data, so a ciphertext cannot be moved to another source.
- **Two routes return them.** `GET /catalog`, only to a signed-in device of a user with access
  to an enabled source **(tested; steps 3, 5, 9 and 10 of the scenario)**; and
  `POST /admin/users/{userId}/sources/{id}/reveal`, only to the administrator, at most 20 times
  an hour and each time with its audit entry. Every other answer shows a source's host, a masked
  username and whether a password is set. Leaving a field empty when editing keeps the stored
  value **(tested: `server/test/secret-exposure.test.ts` checks every other admin response,
  audit entry, event and error)**.
- **What the server cannot prevent:** a device has to have the address to play it, so a
  signed-in user can extract the addresses of their own sources, and anything playing can be
  captured from the network. The controls are who gets an account, that a source stays with
  its owner, and revoking devices. Use only sources you are authorized
  to use, and expect the provider's own connection limits to apply.
- **The source test** (`POST …/sources/{id}/test`) is the only time the server contacts a
  source, at the request of its owner or the administrator. It refuses `localhost`, private,
  loopback, link-local and reserved addresses and `.local`/`.internal` names, reads at most
  64 KiB and stops after 8 seconds **(tested)**.
- The server never downloads or parses a playlist (`docs/backend.md` §1).

### 6.1 Rooms (Watch Party)

- **What a room knows of a channel is its name and its `tvg-id`.** No source, address,
  credential or source id is stored with a room or sent to its members; each member's device
  looks the channel up in its own list. Messages with any other key, and text that looks like
  an address or a credential, are refused **(tested: `social.test.ts`, `room-live.test.ts`, and
  every answer two browsers get in `admin/e2e-live`)**.
- A room is entered only by an invitation of its owner, who must be a friend; friendship needs
  a code and a yes from both. Strangers get `404` **(tested)**.
- A page's WebSocket is opened by a ticket, not by the cookie: signed by the server for one
  room and one session, good for 30 seconds and from the page's own origin only, and sent as a
  subprotocol, never in an address. The session and the seat are looked up when it is used
  **(tested: `room-live.test.ts`)**.
- The room checks sessions and seats again at least once a minute: a revoked device or a
  removed member is cut off **(tested)**.
- **The app's connection for news says that something is new, never what**: no name, room or
  channel (`docs/api.md` §4.6). It is opened with the app's token, never with the cookie; the
  session, not the caller, says whose it is; and a device whose session ends is cut off with it
  **(tested: `inbox.test.ts`)**.
- Chat lives in the room's object only while the room is open, at most 100 messages and 12
  hours. It is not end-to-end encrypted: whoever controls the Cloudflare account could read it.

## 7. On the Android device

| Data | Where | Protection |
|---|---|---|
| Session token, account, catalog (source addresses and Xtream credentials) | `noBackupFilesDir/account.bin` | AES-256-GCM with a key generated in the Android Keystore (alias `zumros-account`), which cannot be exported **(tested on the emulator: `KeystoreAccountStoreTest`)** |
| Cached playlists (channel names, logos, stream addresses) | `filesDir/playlist/` | App-private storage only. **Not encrypted** (§10) |
| Lineup per source (numbers, favorites, hidden, backups) | `filesDir/lineup/account/` | App-private. Channel keys are a `tvg-id` or, without one, the stream address |
| Settings, including the last channel and its stream address | Preferences DataStore | App-private. **Not encrypted** (§10) |
| A signed channel's signed address (`docs/channel-management.md` §1) | Memory only (`WebPlayerSigner`), until 5 minutes before its expiry | Never written anywhere: the last channel keeps the entry's own unsigned address and its token service's address **(tested on the JVM: `MainViewModelSignedChannelTest`)** |
| Sync state | `filesDir/sync/` | App-private; revisions and pending edits, keyed by hashes |

- `android:allowBackup="false"`: nothing is copied to cloud backups or device transfers.
- **Remember me** (`docs/brand.md` §3), on by default, is a setting, not a secret. Off, the
  next start of the app logs the device out with the server and deletes the account file;
  the password is never stored either way **(tested on the JVM: `MainViewModelAccountTest`)**.
- **Release builds refuse a plain-http API address**: the token never crosses the network
  in the clear. Debug builds allow it only so the emulator tests and the UI showcase can use
  a local server. Playlists and streams may use http (owner decision, 2026-12-08), because
  many providers only offer http.
- **What the app sends:** lineup and history entries carry a 12-byte hash of the channel
  key, never a stream address **(tested)**; device reports carry error kinds, never
  addresses **(tested)**. A backup address the user typed by hand is synced as typed.
- **Signed channels:** for an entry with `zumros-token-url`, the app asks the services the
  entry names, with the entry's referrer, an origin taken from it and the entry's user agent
  (else the app's); no cookie, account token or credential. A failure is reported as a
  `sign.…` code, never an address or a signature **(tested on the JVM)**.
- **The microphone** is asked for at the first press on Sesle yaz in a room, and is open only
  while that page listens: leaving the page, the room or the app closes it **(tested on the JVM:
  `WatchViewModelTest`, and over Android's own binding: `SpeechDictationTest`)**. The device's
  speech service, on most TVs Google's, hears the voice under its own terms and gives the app
  words. The app has no sound, records and stores nothing, and sends only the message the viewer
  chooses to send.
- **Logs:** release builds log nothing of their own. Debug builds log playback metrics and
  device facts (channel name, decoder, resolution, timings) to Logcat, never addresses,
  tokens or credentials.
- **The APK holds no secret.** The only configuration built in is the API address, which
  is public (it is the address the app calls).

## 8. Secrets and the repository

| Secret | Lives in | Never in |
|---|---|---|
| `PEPPER`, `SOURCE_KEY`, `BOOTSTRAP_TOKEN` | Worker secrets (`wrangler secret put`); locally `server/.dev.vars` (git-ignored) | git, `wrangler.toml`, the panel build, logs |
| Release signing key and its password | The owner's password manager and one other place; the GitHub environment `release`'s secrets `RELEASE_KEYSTORE_BASE64` and `RELEASE_STORE_PASSWORD`, which reach one step: **Sign the release** in the publishing workflow (`docs/release.md` §3, §8). Until the owner deletes them, also the older repository secrets `ZUMROS_RELEASE_*`, which no workflow of this branch names | git, the APK, any other CI job, workflow logs, artifacts, test output |
| Passwords of Yiğit and Zümra | Only in their heads or password managers | Anywhere else: not even the server has them |

- `.github/scripts/scan-secrets.sh` runs on every push: it fails on tracked key or
  keystore files, `.env`/`.dev.vars` files, private-key blocks, cloud and GitHub tokens,
  assignments to the backend's secret names, long `zt1_` tokens outside tests, and
  playlists that point at a non-reserved host. It prints where, never the value.
- `npm audit` (high and above) runs for the Worker and the panel on every push.
- Tests and fixtures use synthetic data only: `example.com`, `.invalid`, and passwords made
  up per run.
- CI's integration and showcase jobs run the Worker locally with throwaway secrets made on
  the runner, and mask them in the log.
- **The release key** (`docs/release.md` §3 and §8):
  - `tools/release/key-scope.sh` runs on every push and pull request (secret-scan job). It
    fails unless the key's two secrets are named only in the signing step of the one job
    bound to the `release` environment; unless no workflow can take every secret at once
    (`secrets[…]`, `toJSON(secrets)`, `secrets: inherit`); unless every workflow sets its
    token's permissions, with no write but the publishing job's `contents: write`; and when a
    workflow uses `pull_request_target` or `workflow_run`.
  - The release is built without the key, in a job of its own; the signing job runs no Gradle
    and no action but checkout and the artifact ones.
  - `tools/release/check-no-key.sh` searches every file that leaves the signing step, and the
    step's own output before it is shown, for the keystore, its password and the private key
    in every form they could leak in; the step hands nothing on when it finds one.
  - The Android workflow checks on every run that no signing variable reached its build job
    and that its release APK carries no signature. Its signing rehearsal signs with a key
    made for the job and deleted with it.
- **The update manifest is signed** with the release key (`update.json.sig`). The app verifies
  the signature with the installed app's own certificate before it reads the manifest, so a
  changed release, through a stolen GitHub token for example, offers nothing (`docs/release.md`
  §8).

## 9. Audit trail

The server records sign-ins and failed sign-ins, codes created and used, every administrative
change, and every time the administrator opens another account's sources or reports
(`docs/api.md` §5.5), with who, when, on what and whose account. Entries never hold a password,
key, token, code, address or credential **(tested)**.

- An access and its entry are one transaction, or the entry comes first: there is no access
  without its record **(tested)**.
- The newest 5 000 accesses to other accounts are kept, and apart from them the newest 5 000 of
  everything else, so failed sign-ins from outside cannot push an access out **(tested)**.
- The panel's İşlem geçmişi page lists them, for all accounts or for one. No route changes or
  deletes an entry. Whoever controls the Cloudflare account can change the database by hand, the
  log included.

## 10. Known gaps and accepted risks

| # | Gap | Risk | What would fix it |
|---|---|---|---|
| S1 | Cached playlists and the last channel's stream address are stored unencrypted in app-private storage | On a rooted device, or through `adb run-as` on a **debug** build, someone with the device can read stream addresses (which for many providers include credentials). Release builds are not debuggable | Encrypt the playlist cache with a Keystore key; costs CPU on every start of a large playlist, so measure on the Mi Stick first |
| S2 | Any signed-in device can extract the addresses of the sources it may play (§6) | A user can copy a source | Inherent in client-side playback. Limit accounts and access; revoke devices |
| S3 | No two-factor sign-in | A guessed or phished password signs in | Rate limits slow guessing; use a long, unique password. A TOTP second step could be added later |
| S4 | Losing `PEPPER` invalidates every password; losing `SOURCE_KEY` makes stored sources unreadable | Service outage, not a leak | Keep both in a password manager (`docs/operations.md`) |
| S5 | Builds older than the account era kept an Xtream sign-in in `noBackupFilesDir/xtream-account.bin` (encrypted with a Keystore key). The current app no longer reads or deletes it | An old encrypted file stays on a device that had such a build | Uninstalling the app removes it. Deleting it automatically is an owner decision: it is the user's data |
| S6 | Workers Free plan limits (`docs/backend.md` §1) are not verified on the day of deployment | Requests could be refused under load | Check the plan's limits when deploying |
| S7 | Nothing has been tested on the Mi Stick or a deployed Worker | Device- or network-specific failures | `docs/testing.md` §7 lists what the owner checks |
| S8 | The release environment's rules (default branch only, the owner's approval) and the repository's Actions settings cannot be read from the cloud sessions that wrote the workflow | Without the branch rule, a workflow that names the environment receives the key from any branch, so whoever can push a workflow (a person or a token with write access) could take it; without the approval, any run from the default branch signs | The owner sets them up and checks them (`docs/release.md` §3); the publishing workflow has never run |
| S9 | The four older repository secrets `ZUMROS_RELEASE_*` still hold the key until the owner deletes them | Repository secrets reach every workflow of every branch; older branches' Android workflow still names them | Delete them once a release run has signed with the environment's secrets (`docs/release.md` §3, step 5) |
| S10 | A genuine release that was withdrawn can still be served again by whoever controls the release's files: its manifest's signature stays valid. It must still be newer than the installed app | A device could be offered a version the owner withdrew | A manifest expiry or a list of withdrawn versions, signed with the key; not built |
| S11 | After the same update failed twice, the viewer may put it off for 6 hours at a time (`docs/release.md` §8) | A device that keeps failing stays on its installed version, for 6 hours at a time; nothing unverified is installed | Accepted at the owner's request (2026-12-16): the alternative keeps the viewer out of the app |
| S12 | The administrator reaches every account: its sources with their credentials (§6), and a session of its own through a sign-in code, an approved TV or a password-reset invite. The owner asked for this power on 2026-12-27 | Whoever holds the administrator's password or an open administrator session reaches every account's sources | Accepted. Role only, every access in the audit trail, reveals limited to 20 an hour. A long, unique password and signing out of borrowed browsers matter most; asking for the password again before a reveal is possible, not built |
| S13 | The copies made before a deploy lie in the same Cloudflare account as the live database, and hold what it holds: password verifiers, hashed tokens, sealed sources, sessions as they were. What is deleted later stays in them until the copy is deleted | They protect against a bad deploy or an accident in the data, not against the loss of the account. Whoever reads the account reads the copies; without `PEPPER` and `SOURCE_KEY` passwords and sources stay closed | Delete old copies (`docs/operations.md` §5). An encrypted copy outside Cloudflare is not built |
| S14 | After a restore, a password changed since the copy is the old one again, and a friend removed since is back | A password that had leaked works again | Sign-outs and disabled accounts are carried over **(tested)**; change such a password again (`docs/operations.md` §5) |
