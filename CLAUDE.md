# ZUMROS TV

ZUMROS TV is a private live-TV ecosystem for two people: a premium, native **Android
app** for Android TV and Android phones, a small **backend** (Cloudflare Worker + D1) and a
web **panel**. Each account adds, on the web, the M3U/M3U8 playlists and Xtream Codes
accounts it is authorized to use; only its own signed-in devices get them. The app's
primary target is the **Xiaomi Mi Stick, model MITV-AXTU0, running Android TV OS 14 (API
level 34)**. Its goal is smooth, reliable HD live playback, particularly on low-memory TV
devices.

**Performance is the highest priority.** When a choice trades performance
against convenience, features or code elegance, performance wins.

## Status

- **Private ecosystem** (2026-12-09, branch `claude/zumros-ecosystem`, at the owner's
  directive): accounts for Yiğit (admin) and Zümra (user), devices with revocation, sources
  managed only by the admin and shared by default, sync of favorites, numbering and the
  last channel, the admin panel, and a touch layout for phones.
  - Backend `server/`, panel `admin/`; why Cloudflare and not Firebase: `docs/backend.md` §1.
  - Docs: `docs/api.md`, `security.md`, `deployment.md`, `operations.md`, `release.md`,
    `testing.md`.
  - CI: `.github/workflows/backend-web.yml` runs the backend and panel tests, the panel's
    browser tests, the secret scan and the 11-step scenario against a local Worker.
  - The import screen is gone: users never type a playlist address.
  - Deployed by the owner on 2026-12-10 with Cloudflare's Git build (`docs/deployment.md`);
    the server address is built into CI's APKs. Not tested on the device.
- **Brand experience** (2026-12-10, branch `claude/practical-heisenberg-rw0hi5`, at the owner's
  request): a one-second brand intro at launch, a redesigned sign-in (brand, show password,
  Remember me, progress in the button, an error panel), and a connection screen. The owner chose
  direction B the same day: the Z logo, rose gold and blush on plum, Manrope; applied, with the
  icon and the TV banner (`docs/brand.md`). From the owner's third set of reference screens: the
  logo and a clock over the picture, a framed pairing code, and Kanal listesi on the error
  panel. Not tested on the device.
- **Interface rebuilt from the owner's design reference** (2026-12-11, same branch, at the
  owner's request): the reference's A+C direction replaces the sidebar interface.
  - A floating channel panel with the categories inside it, a bottom banner, and a top bar with
    the logo and the clock.
  - A dialog for a channel's actions, search on the panel's own Turkish keys, and a Settings
    screen that holds only settings that work.
  - The same components on phones. Every time shown is Turkey's.
  - Focus is drawn from the focus system, so an element focused as it appears shows it
    (found in the showcase's screenshots, fixed the same day).
  - Playback, recovery, the lineup and the stored data are unchanged.

  `docs/design.md`. Not tested on the device.
- **Phone launcher icon** (2026-12-11, same branch, at the owner's request, replacing the
  earlier decision to have none): `MainActivity` is the `LAUNCHER` and the `LEANBACK_LAUNCHER`
  entry, and debug builds turn LeakCanary's own launcher entry off. `tools/launcher/check.sh`
  checks the entries and real starts of both builds on phone and TV emulators
  (`.github/workflows/launcher-check.yml`, `docs/testing.md`). Not tested on a real phone or
  on the TV.
- **Pairing for Zümra's TV** (2026-12-10, same branch, at the owner's request): the release APK
  has no password form. The TV shows a code; the admin approves it in the panel (Cihazlar → TV
  eşleştir) for Zümra's account; the TV opens by itself and resumes the last channel from then on.
  No password, token or admin secret is in the APK. Revoking the TV in the panel shows a new
  code. `docs/api.md` §2.4.1, `docs/security.md` §4, `docs/brand.md` §3. Server migration
  `0002_pairings.sql` goes live only when the owner deploys. Not tested on the device.
- **Admin panel in Turkish** (2026-12-11, same branch, at the owner's request): every text of
  the panel is Turkish (`admin/src/strings.ts`), and the app's pairing screen names the panel's
  page and section as the panel shows them (Cihazlar, TV eşleştir; `app-strings.test.ts`). The
  panel's browser tests also fail on a cut button label, a wrapped card label and cards that
  touch. Its colours are still the ones from before the brand.
- **In-app updates** (2026-12-15, branch `feat/atv-official-live-shortcut`, PR #8; mandatory
  since 2026-12-16 at the owner's request): a newer release published on GitHub puts a branded
  update screen in front of the release build and holds playback until Android has installed
  it. GÜNCELLE downloads with a percent and a bar; the APK is verified (checksum, package,
  a higher version, the signing certificate) before Android's installer opens and asks the
  viewer; a failure stays on screen with TEKRAR DENE. A device that cannot install may go
  on, for the session, and the same failure again may put the update off for 6 hours (below).
  Nothing installs by itself. `docs/release.md` §8, `docs/design.md` §3.11. v0.2.0 is
  the first release (2026-12-24). Updating to it was not tested on the device.
  - Recovery (2026-12-16, at the owner's request): TEKRAR DENE asks GitHub again before
    anything else, and so does every return to the app while the update waits on screen (at
    most once per 15 s). A withdrawn release, or one that offers nothing this app can install,
    lets the app go; an unreachable GitHub keeps it closed and says so. A release signed with
    another key than the installed app's is never offered, and a package that failed
    verification is not downloaded again in that session. Tested on the JVM and the emulator
    only.
  - Publishing (2026-12-16, at the owner's request): the Publish release workflow builds only
    a `v<versionName>` tag on the default branch, requires the APK's one certificate to be the
    pinned release certificate (`tools/release/release-certificate.sha256`) and its
    `versionCode` to be above every earlier release and version tag, makes the release as a
    draft, and makes it public and the latest only once the draft's files match the checked
    ones. Its scripts are tested against a stand-in for GitHub (`release-checks-test.sh`); it
    published v0.2.0 on 2026-12-24.
  - From the owner's review of the independent audit (2026-12-16, at the owner's request):
    - Putting off: once the same update failed a second time in a session (not a failed
      verification), Şimdilik devam et opens the app as it is for 6 hours, in memory only;
      nothing is installed, and no check is relaxed.
    - The release key reaches one step: the publishing workflow builds unsigned, and only its
      `sign` job, bound to the GitHub environment `release`, signs (`sign-release.sh`).
      `key-scope.sh` holds every workflow to that on every push; `check-no-key.sh` searches
      what leaves the step; CI rehearses the step with a throwaway key. The Release key
      workflow and `create-key.sh` are gone. The environment, its rules and its secrets are
      the owner's to set up (`docs/release.md` §3); not done or checked from here.
    - The workflow reads the tag and the versions again just before publishing, checks the
      draft's notes and target commit, deletes only its own unpublished draft, and fails
      naming anything it leaves.
    - The manifest is signed with the release key (`update.json.sig`) and verified with the
      installed app's certificate before it is read.
    - Android 9 to 13 run the package checks on emulators (`ota-compat.yml`), which found and
      fixed signer reading on Android 9 and 10. GitHub's 403 and 429 limit answers are tested
      as unreachable.
- **Signed channels** (2026-12-16, same branch, at the owner's request, for ATV, which the owner
  states has allowed it): a playlist entry with `zumros-token-url` is signed by its
  broadcaster's own metadata and token services as each load starts and plays as HLS; the
  signed address stays in memory and is signed anew when the stream refuses it. It replaces
  the branch's earlier ATV-only resolver, its committed ATV playlist and the Worker's
  `/atv.m3u`. `docs/channel-management.md` §1. Not tested on the device, and the real services
  have not been asked from here.
- **Own sources, friends and Watch Party** (2026-12-26, branch
  `claude/watch-party-179830563225131`, at the owner's request): not deployed, not released,
  tested only against a local Worker, in Chromium and on the TV emulator.
  - Every source has one owner. Accounts add their own on the web (Kaynaklarım); no other
    account can list or change them (the administrator: below). Sources from before keep working
    for whoever used them until the administrator gives each an owner; migration
    `0003_source_owner.sql`, `docs/api.md` §4.4 and §5.4, `docs/security.md` §6.
  - Friends by code and a yes from both, private rooms of 8 by invitation, chat, reactions and
    the room's channel over one WebSocket per open room (a Durable Object); migration
    `0004_social.sql`, `docs/api.md` §4.5.
  - The web pages (`admin/src/watch`) are for every account and for phones, iPhone first: they
    chat, react and run the room, and play no stream. The app shows Watch Party on the TV only
    (`ui/watch`, `core/watch`, `docs/design.md` §3.12).
  - An invitation reaches the TV at once (2026-12-27, at the owner's request): while the app is on
    the TV's screen the server tells it that something is new, never what, over a second
    WebSocket (`GET /me/live`, `InboxObject`, `core/watch/InboxLive.kt`; `docs/api.md` §4.6).
  - Voice typing on the TV (2026-12-27, at the owner's request): Sesle yaz writes a message down
    by the device's own speech service (`core/speech`, `speech/SpeechDictation.kt`), shows it,
    and sends it only when the viewer says so. The emulator tests use a service that hears a
    script; no real voice, remote or speech service has been tried.
- **The administrator opens any account** (2026-12-27, same branch, at the owner's request,
  replacing the rule of 2026-12-26 that kept the administrator out): its sources with their
  stored credentials, its devices and reports (Kullanıcılar → Hesabı aç), by role only and with
  every access in the audit log; migration `0005_admin_access.sql`, `docs/api.md` §5.4,
  `docs/security.md` §6 and §9. A normal account still reaches only its own sources. Tested in
  `workerd` and Chromium only.
- **Preparing to go live** (2026-12-27, same branch, at the owner's request; nothing deployed):
  - The deploy script copies the database into one of its own before new server code or a
    migration, compares the copy row by row, tries the migrations on it, and stops on any doubt
    with the live version untouched. A restore moves the Worker to a new database made from a
    copy (`server/scripts/restore.mjs`, `docs/operations.md` §5).
  - `tools/rehearsal` goes from the live version (`live-version`) to this one, back, forward and
    through an accident and its restore, with the real scripts, Worker and D1 engine, on every
    push; it also meets the released app with this server and this app with the older one.
    `way-back.sh` makes the older code deployable again (`docs/deployment.md`, "Going back").
  - `rehearse.mjs --cloudflare` does the same on real Cloudflare beside the live Worker, in the
    build of a project of its own, `zumros-tv-prova` (the owner agreed to it on 2026-12-30), whose
    root directory is `tools/rehearsal/cloudflare`. `server/scripts/own-project.mjs` keeps every
    other project's build off the live database, wrangler's own commands included. The
    word in `tools/rehearsal/on-cloudflare` says what a build does; what is there at the end stays
    until the owner agrees to its deletion. The project is the owner's to create; not run yet.
  - The owner's test plan for the TV, the iPhone and a real stream, in Turkish:
    `docs/gercek-cihaz-testi.md`. None of it has been done.
- Requirements confirmed on 2026-12-08 (below).
- Architecture, dependency evaluation and milestone plan: `docs/architecture.md`.
- **Sources and channel management** (2026-12-09, branch `feature/iptv-channel-management`,
  at the user's request): Xtream Codes sign-in, refresh, and a personal lineup (custom
  numbers and order, favorites, hidden channels, search, categories). Details, tests and
  open items: `docs/channel-management.md`. Not tested on the device.
- **Same-channel stream recovery** (2026-12-09, same branch, at the user's request): a
  failing or stalled stream is retried, then the channel's own other addresses are tried:
  Xtream's other declared format, and backups the user linked. Never another channel.
  Details and limits: `docs/channel-management.md` section 4. Not tested on the device.
- **Review fixes on PR #1** (2026-12-09):
  - Recovery never returns to an address it left, and it stops loads it abandons.
  - A changed stream under the same key, such as another Xtream account, replaces the playing request.
  - A refresh can no longer overwrite a newer source.
  - Back from search restores focus.
  - The channel list is a narrow translucent sidebar with the editor beside it. Since K10
    it is a single column, 33 % of the width, with the categories in a panel beside it.
    (Replaced on 2026-12-11 by the floating channel panel.)

  Details in `docs/channel-management.md`. Not tested on the device.
- **Release-blocker fixes from the independent audit** (2026-12-09, PR #1):
  - The last channel is saved at its first frame (R2).
  - A live stream that ends is reconnected, at most 6 times in 10 minutes (R10).
  - Falling behind the live window is recovered at most 3 times in 60 s (R4).
  - Repeated stalls warn or move to the channel's backup (K3).
  - A frozen picture is detected (K6).
  - Buffer profiles are candidates (K2).
  - Server refusals, busy answers and dropped connections are handled apart, with separate
    playlist and stream timeouts (K4).
  - The sidebar is a single column (K10; replaced on 2026-12-11 by the floating panel).

  Details: `docs/channel-management.md` sections 4 and 5, `docs/architecture.md` §4 and §8.
  Not tested on the device.
- **Milestone 1 code is implemented** (2026-12-08): playlist import, Media3
  playback, channel up/down, channel list overlay, loading/buffering/error
  states, debug metrics, debug-only test channels. CI builds the debug APK and
  runs unit, lint and emulator tests.
- **Not yet done for M1:** any testing on the MITV-AXTU0, playback of a real
  authorized stream, the device facts below, and the performance baseline.
  Nothing may be described as tested on the device until it has been.
- **Channel browsing and startup requirements confirmed** (2026-12-09), below.
  The M1 code already browsed channels over live video and resumes the
  last channel. Since the R2 fix (2026-12-09) it saves the last channel that played, at
  its first frame, and handles a last channel that has disappeared from the playlist.
  Details in `docs/architecture.md` §3 and §6. Not tested on the device.
- **UI showcase** (2026-12-09): emulator screenshots of the app's screens, taken at commit be6f017
  with the K10 sidebar, are in `docs/ui-showcase.md`. They are regenerated by
  `.github/workflows/ui-showcase.yml` using `tools/showcase/`. The emulator's keyboard gives the
  app no height and covers the bottom of the search results (shot 26).
  - **Bug found there, fixed 2026-12-09:** the OK press that opened the channel
    list could activate a control in it.
  - **Fix:** `TvScreen` now consumes the repeats and the release of any press it
    handled, whatever overlay has opened since.
  - **Regression tests:** `TvFocusTest`.

## Product requirements (confirmed)

Features:

- Accounts created by the administrator, at most ten (`MAX_USERS`; two until 2026-12-26): Yiğit
  (administrator) and Zümra (user) so far; no public registration. Roles are enforced by the
  server only. Every account may sign in on the web.
- Android TV and Android phones, any number of devices per account, each listed and
  revocable; a revoked device loses access at once. Added 2026-12-09.
- Sources (M3U, M3U8, Xtream Codes) belong to the one account that added them on the web, and
  reach only that account's signed-in devices. Nothing is shared, copied or visible to another
  user's account (owner, 2026-12-26; until then the administrator's, shared by default). The
  administrator may open any account and its sources when needed, by role only, and every such
  access is recorded (owner, 2026-12-27). Nobody types an address or credentials on a TV.
- Watch Party: friends, private rooms by invitation, chat and reactions, and a shared channel
  that each member plays from their own source. A room knows a channel's name and `tvg-id`,
  never an address, credential or source id (owner, 2026-12-26).
- After sign-in and sync the app opens straight into the channels; without sign-in it shows
  the sign-in screen; without a source, a clean empty state. Added 2026-12-09.
- A responsive web panel: own sources and Watch Party for every account; users with their
  sources, devices, diagnostics and audit for the administrator.
- Channel categories and logos.
- Search and favorites.
- Personalized channel ordering (confirmed 2026-12-09): the per-source personal
  lineup below, described in `docs/channel-management.md`.
- Full-screen live video playback.
- Channel up/down with the TV remote.
- EPG, when the playlist supplies one.
- Persistent user settings.
- Clear loading, buffering and playback-error states.
- Sources: an M3U/M3U8 playlist URL, or an Xtream Codes account (server, username,
  password; live TV only), entered on the web by the account it belongs to.
- A personal lineup: reorder channels, give them custom numbers, hide them without
  deleting, kept across refreshes and restarts and synced between the user's devices.
  Added on 2026-12-09.
- Recovery from a failing or stalled stream through the same channel's other addresses
  only, never by switching channel. Added on 2026-12-09.
- In-app updates from the owner's GitHub releases (release builds): a newer release is
  mandatory, verified on the device, and installed only through Android's own installer,
  which asks the viewer. Added 2026-12-15; mandatory since 2026-12-16.

### Channel browsing (confirmed 2026-12-09; the panel's form by the owner on 2026-12-11)

- The default way to browse channels is a **floating channel panel at the left of the
  screen**, about a third of its width. It replaces the sidebar confirmed on 2026-12-09
  (the owner's design reference, `docs/design.md`).
- While the panel is open, live video keeps playing around and behind it whenever
  playback is active. Opening or using the panel never pauses or stops it.
- The panel is fully navigable with the D-pad and shows a clear focus
  indicator.
- The currently playing channel is marked differently from the focused channel.
- Categories, favorites, search, settings and the user's personalized channel order are
  all reached from the panel.

### Startup (confirmed 2026-12-09)

- On launch, the app automatically resumes the **last successfully watched
  channel**, without waiting for the user.
- The last watched channel is persisted locally on the device.
- If the device is not signed in, the app opens the sign-in screen; if the account has no
  source yet, it shows the Sources screen's empty state.
- If the last channel is no longer in the playlist after a refresh, the app
  handles it gracefully. It neither fails silently nor keeps playing a stale
  stream: it shows the channel panel with a short explanation, or another
  appropriate fallback.

How these work, and what the M1 code does today, is in `docs/architecture.md`
§3 (cold start) and §6 (M1 follow-ups).

Constraints:

- Legal, authorized live streams only.
- Accounts only on the owner's own backend. No public registration, subscriptions,
  analytics, crash reporting or third-party backend SDKs.
- No paid service is activated and nothing is deployed or published without the owner's
  explicit approval.
- Keep dependencies minimal: only what **Dependencies** below allows.

Not in scope, because they aren't in the confirmed feature list. Add one only
if the user asks: DRM-protected streams, recording, timeshift or catch-up,
background audio, picture-in-picture, portal/MAC provider logins, Xtream Codes
video on demand and series, parental controls, remote crash reporting.

Legal-content rules:

- The app ships **no** playlists, channel lists or stream URLs. Everyone adds only sources
  they are authorized to use; the server stores them encrypted.
- Never commit a real playlist or a real channel or stream URL: not in code,
  tests, fixtures or docs. Fixtures use reserved domains (`example.com`, `.invalid`).
- The sign-in screen states that the app includes no channels and that everyone adds only
  sources of their own that they are authorized to use.

## Target device

| | |
|---|---|
| Device | Xiaomi Mi Stick, model MITV-AXTU0 |
| OS | Android TV OS 14 (API level 34) |
| UI canvas | 1920×1080 px. At the usual TV density of 320 dpi (xhdpi) that is 960×540 dp; confirm with `adb shell wm density` |

The hardware facts below are **not verified yet**. Don't assume RAM size, decoder
capabilities or remote keys. Measure them on the device in Milestone 1 (checklist
in `docs/architecture.md`) and fill in this table.

| Fact | Value |
|---|---|
| Total RAM, `memoryClass`, `isLowRamDevice` | not measured |
| Hardware video decoders (codec, max profile/level, tunneling) | not measured |
| Display mode and density | not measured |
| Remote keys: CH+/CH−? media keys? digits? | not measured |
| Document picker (`ACTION_OPEN_DOCUMENT`) available | not measured |

Performance results count only when measured on this device. Emulator numbers are not evidence.

## Decisions

### Resolved

| Topic | Decision |
|---|---|
| Application ID | `tv.zumros.app` (confirmed 2026-12-08; cannot change after publishing) |
| `minSdk` / `targetSdk` | `minSdk` 28 (Android TV 9+), confirmed 2026-12-08. `compileSdk` 37.2 (Compose 1.13 needs 37.1+), `targetSdk` 37 |
| Plain-HTTP (cleartext) URLs | Allowed for user-imported playlist, EPG, stream and logo URLs (confirmed 2026-12-08); HTTPS also supported |
| Form factor | Android TV and phones (2026-12-09): neither `leanback` nor a touchscreen is required. TV uses the D-pad layout; a touchscreen without a TV UI mode gets the touch layout (`ScreenLayout`). `MainActivity` is the app's only launcher entry in every build: `LAUNCHER` for a phone's app drawer (owner, 2026-12-11, replacing the earlier decision to have no phone icon), `LEANBACK_LAUNCHER` for the TV home screen, and `INFO` as the package's front door. Debug builds turn LeakCanary's own launcher entry and shortcut off (`LaunchEntryTest`, `tools/launcher/check.sh`) |
| Language and build | Kotlin, Gradle Kotlin DSL, version catalog `gradle/libs.versions.toml`; latest stable SDK, AGP and Kotlin at bootstrap |
| Content | M3U/M3U8 playlists and Xtream Codes accounts their owner is authorized to use; nothing bundled |
| Stream types | HLS (M3U8), plus HTTP progressive and MPEG-TS, which Media3 plays without extra modules |
| EPG source | The XMLTV file the playlist header points to (`url-tvg` / `x-tvg-url`), plain or gzip. No separate EPG URL entry |
| Backend | Cloudflare Workers + D1 on the owner's account (`docs/backend.md` §1: Firebase's server code needs a paid plan). REST `/api/v1` (`docs/api.md`); the Worker also serves the admin panel. The app fetches only that API, the playlist, EPG, stream and logo URLs of its sources, the services a playlist entry names to sign its address, and (release builds) GitHub's latest release for updates |
| Accounts and devices | At most `MAX_USERS` (10) accounts, made by the admin; passwords derived with PBKDF2 on the client, never sent; one revocable token per device, stored only as a hash on the server (`docs/security.md`) |
| Server address | Built in at build time (`ZUMROS_API_BASE_URL` / `-Pzumros.apiBaseUrl`); without it the sign-in screen asks. Release builds refuse `http` for the API |
| Analytics | None. Performance metrics are local and debug-build only, never transmitted |
| DRM | Not supported. A protected stream shows an "unsupported stream" error |
| Signed streams | A playlist entry may name its broadcaster's token service (`zumros-token-url`, 2026-12-16). The device asks the broadcaster's own metadata and token services as each load starts, as its web player does, and keeps the signed address in memory only, until 5 minutes before its expiry. A refused signature is signed anew, at most 3 times in 10 minutes. Nothing is forged, extended or stored; no real service address is in the repository (`docs/channel-management.md` §1) |
| Settings storage | Preferences DataStore |
| Account data on the device | Token, account and catalog (source addresses and Xtream credentials) only in `noBackupFilesDir/account.bin`, AES-256-GCM with a key generated in the Android Keystore. Never in DataStore, caches, lineup files or logs; the cached Xtream playlist holds `xtream:///live/<id>` placeholders, resolved in memory at playback. A `401` deletes all of the account's data on the device |
| Backups | A verified copy in a database of its own before every deploy that changes the server, never deleted by the script; a restore makes a new database and touches neither the copy nor the damaged one (2026-12-27, `docs/operations.md` §5) |
| Sync | Settings and per-source lineup documents, merged per entry by time on the clients (`docs/backend.md` §5). Channel keys leave the device only as hashes |
| Channel lineup | Custom numbers, favorites, hidden channels and linked backup streams per source, keyed by channel key, in `filesDir/lineup/account/` (one small text file per source), synced with the account |
| Stream recovery | Only addresses of the playing channel: Xtream's other declared format of the same stream id, and backups the user linked (another playlist entry or a typed address). Entries are never linked automatically, only suggested. A working address is remembered in memory for the session; the channel's own address is never replaced |
| Dependency injection | Manual: one `AppContainer` built in `Application`. No DI framework |
| Modules | Single `:app` module; a `:baselineprofile` test module is added in Milestone 5 |
| Navigation | A small typed back stack in app code. No navigation library |
| UI toolkit | Compose + `androidx.tv:tv-material`. No Leanback, no XML layouts |
| Watch Party's look | Amber and champagne on anthracite (`WatchPalette`), in its own screens and in the player while the TV is in a room; rose gold and plum everywhere else (owner, 2026-12-25; `docs/design.md` §3.12) |
| Voice typing | Android's `SpeechRecognizer`, in a Watch Party room on the TV only (owner, 2026-12-27). It needs `RECORD_AUDIO`, asked for at the first press and used only while the page listens; the app handles no sound itself. Without a speech service the button is not shown (`docs/security.md` §7) |
| Visual style | Original, minimalist and dark: the owner's direction B (2026-12-10), rose gold and blush on dark plum, Manrope (`docs/brand.md`), in the A+C form of the owner's design reference of 2026-12-11: cinematic premium and luxury minimal (`docs/design.md`) |
| UI language | Turkish only (owner, 2026-12-10): `values/strings.xml` is Turkish (`tools:locale="tr"`), with no other locale. Debug-only metrics stay English. The admin panel is Turkish too (owner, 2026-12-11; `admin/src/strings.ts`, `<html lang="tr">`); the API's own error sentences stay English |
| Release sign-in | Pairing only (owner, 2026-12-10): `BuildConfig.PAIRING_ONLY` is true in release builds, which show a code for the admin to approve in the panel instead of a password form. Debug builds keep the form for tests and the showcase, and pair too when started with `--ez pairing true` (`PairingMode.kt`, `docs/brand.md` §3) |
| Remembered session | Beni hatırla, on by default, kept in settings. Off, the next start of the app signs the device out with the server and asks to sign in (owner's brief, 2026-12-10; `docs/brand.md` §3) |
| Brand | Direction B, chosen by the owner on 2026-12-10: the Z symbol and wordmark (`assets/branding/`, `ui/brand/BrandMark.kt`; the wordmark's ZUMROS in white, TV in rose gold), the palette below, Manrope (SIL OFL 1.1, bundled in `res/font`), the icon and TV banner as vectors. Dark only. To be checked on the TV (`docs/brand.md`) |
| Welcome | The account's display name is greeted ("Hoş geldin, Zümra") for 4 s after sign-in and at each start with a saved account, without taking focus (owner, 2026-12-10) |
| Channel browsing | A floating channel panel at the left over live video, holding categories, favorites, search, settings and the personalized order (confirmed 2026-12-09; the panel's form by the owner on 2026-12-11) |
| Startup | Resume the last successfully watched channel; the sign-in or pairing screen when the device is not signed in; the channel panel as the fallback when that channel has gone (confirmed 2026-12-09) |
| Time | Every time the app shows is Turkey's (`Europe/Istanbul`), whatever zone the device is set to (owner, 2026-12-11; `ui/components/ClockText.kt`) |
| Viewer settings | The picture's shape (fit, fill, stretch), the banner's time, the logo and clock, and the buffer profile are the viewer's choices on one device: in DataStore (`ViewerPrefs`), kept at sign-out, never synced. Settings shows only settings that work (2026-12-11, `docs/design.md` §3.8) |
| In-app update | Release builds only (owner, 2026-12-16). The channel starts first; a newer release then blocks the app behind the update screen and holds playback. Only GitHub's answer closes or opens the app: an unreachable check blocks nothing and lifts nothing, and a withdrawn release lifts the block at the next check, at TEKRAR DENE or on a return. A release whose manifest names another certificate than the installed app's only one is not offered. The APK goes to Android's installer only after its SHA-256, package, `versionCode` (higher only), `versionName` and its one signing certificate (the manifest's and the installed app's) pass, again before every attempt; a refused package is not downloaded again in that session; files stay in `cacheDir/updates`, emptied at the next start. Where the device cannot open the setting or the installer, the viewer may go on for the session; after the same failure a second time (never a failed verification), the viewer may put the update off for 6 hours, in memory only, installing nothing. A release is offered only when its manifest is signed by the installed app's key (`update.json.sig`). A release is published only by the Publish release workflow: built without the key, signed in one step of the only job bound to the `release` environment, a draft first, public and the latest only once its APK is signed only with the pinned release certificate, its `versionCode` is above every earlier release and version tag (read again just before publishing, with the tag), its tag is `v` + `versionName` and the draft's files are the checked ones (`docs/release.md` §8) |

### Unresolved: need the user's decision

Decisions 1–3 (application ID, `minSdk`, cleartext) were resolved on 2026-12-08 and moved to the table above.
Decision 8 (UI languages) was settled by the owner on 2026-12-10: the app is in Turkish.
Decision 9 (a phone launcher icon) was settled by the owner on 2026-12-11: phones show the icon.
Decisions 4 (import sources) and 5 (number of playlists) were settled by the owner's directive of
2026-12-09, changed on 2026-12-26: each account enters its own sources on the web, and can have
several, one playing at a time.

| # | Decision | Options | Recommendation | Needed by |
|---|---|---|---|---|
| 6 | EPG scope | Now/next and the rest of today, shown in the banner and channel list; or a multi-day grid guide | Now/next + today. It fits in memory without Room; a grid guide would justify Room | M4 |
| 7 | Stream types beyond HLS and HTTP progressive/TS | DASH without DRM (+1 Media3 module), RTSP (+1 module), RTMP, UDP multicast | None until a playlist you use needs one | When needed |

### Settled by measurement on the device

These are settled by measurement, not opinion:

- buffer durations and byte cap, and which buffer profile is the default
- tunneled playback on or off
- logo memory and disk cache sizes
- channel-zap settle delay and buffering-indicator delay
- how long voice typing waits for a speech service before it asks another, and for a busy one
- HTTP timeouts for playlists and streams, and the waits after a refused or busy answer
- the signing services' timeouts and how many signature renewals a window allows
- stream-recovery stall and start timeouts, retry delays, and the per-window limits
  (live reconnects, live-edge recoveries, short stalls, frozen-picture timeout and reloads)
- whether EPG data needs Room because it doesn't fit its memory budget

Record each value and the measurement behind it in `docs/architecture.md`.

## Architecture

This is a summary. Details, data flows and the player design are in `docs/architecture.md`.

- **Video-first single Activity.** One full-screen `SurfaceView` sits at the
  bottom; Compose layers draw above it: the info banner and the top bar, the
  floating channel panel at the left, search, a channel's dialog, and the
  full-screen Settings, sources and sign-in. Layer changes never recreate
  the video surface, and video keeps playing behind the panel.
- **One player.** `PlayerController` owns the only `ExoPlayer`. It is created in
  `onStart`, released in `onStop` and reused for every channel switch. An address a
  broadcaster signs is signed inside its load path (`StreamSigner`, `WebPlayerSigner`).
- **Data.**
  - `PlaylistRepository`: download, file cache, streaming M3U parse, in-memory `ChannelIndex`.
  - `EpgRepository`: streaming XMLTV parse, filtered to the playlist's channels and a time window.
  - `SettingsRepository`: Preferences DataStore.
  - `LineupRepository`: the per-source lineup files (`core/channels`).
  - `XtreamClient`: an Xtream source's channel list (`core/xtream`).
  - `AccountRepository` (`core/account`): sign-in, the catalog, sync and revocation, over
    `ApiClient` (`core/remote`); the encrypted `AccountStore` (key from
    `data/credentials/KeystoreKeys`) and `SyncStateStore` (`core/sync`).
- **Backend and panel.** `server/` (TypeScript Worker, no runtime npm dependency) and
  `admin/` (Vite + React). Authorization lives only in the Worker.
- **UI state.** MVVM with one `UiState` `StateFlow` per screen and a
  `Channel(Channel.BUFFERED)` effects stream (`android-dev`). ViewModels are
  built with `viewModelFactory { initializer { … } }` from `AppContainer`.
- **Errors.** Repositories are the error boundary: they return `Result` with a
  sealed error type, and `IOException` never reaches the UI (`android-data-layer`).
  `PlayerController` maps `PlaybackException` to a UI-level playback error the same way.

### Rules

- Identify a channel by a stable key: its `tvg-id` when present and unique,
  otherwise its stream URL. Favorites, the personalized order, the last channel
  and focus restoration use the key, never a list index.
- Inject `CoroutineDispatcher`s. Never hard-code `Dispatchers.IO` / `Dispatchers.Main`.
- **No background work**: no WorkManager, services, alarms or polling loops. Two exceptions, at
  the owner's request. While the app is on a TV's screen and signed in, a WebSocket stays open
  that says when an invitation, a friend's request or the account's room is new (2026-12-27), and
  another while it is in a Watch Party room (2026-12-26); neither asks on a timer. Where the first
  cannot stand, invitations are looked for only at a start, a return, on opening Watch Party and,
  at most once a minute, as the viewer changes channel or opens the channel panel.
  And (2026-12-10) the release build's pairing screen asks every 5 s whether
  its code was approved, only while that screen is on screen and for at most 15 minutes. The
  playlist and EPG refresh on app start when stale, or when the user asks. The catalog and
  synced documents are checked at start-up, on resume (at most once per interval) and on
  Check again; edits are sent once keys pause and when the app leaves the screen. Release
  builds check for an update 3 s after start; on resume at most once an hour (5 minutes after
  a check that could not reach the release), or, while the update screen waits for the viewer,
  on every resume at most once per 15 s; when the network returns after a check that could not
  reach the release, 15 s after that check at the soonest; and at TEKRAR DENE.
- **Streaming, bounded parsing.** Read playlists line by line and XMLTV with
  `XmlPullParser`. Never load a whole file into a `String`. Enforce a maximum download size.
- **Startup never waits for the playlist.** The last successfully watched
  channel is stored with the settings, stream URL included, so playback starts
  before the playlist is parsed. A channel counts as successfully watched once
  its first video frame has rendered; a channel that never played is not saved.
  When the playlist has loaded, the saved channel is checked against it
  (`docs/architecture.md` §3).
- With a single module, `modularization` doesn't apply. Still keep declarations
  `private` wherever they can be.
- `core/` (playlist, playback, channels) is pure Kotlin with no Android imports.
  Media3, DataStore and Compose code lives outside it, behind its interfaces
  (`PlaybackEngine`, `SettingsStore`).
- **Test mode.** Debug builds bundle synthetic test channels in
  `src/debug/assets/testmode` (generated by `tools/generate-test-streams.sh`).
  Only the `asset` scheme reaches them, and release builds contain none. They
  prove the pipeline works, not real-stream or device performance.

## Playback and performance rules

This is the highest-priority section. Every rule here has a test or a measurement behind it.

**Player**

- Media3 ExoPlayer is mandatory. Use exactly one instance and switch channels
  with `setMediaItem` + `prepare`. Never create a player per channel or per screen.
- Create the player in `onStart` and release it in `onStop`. Clear the video
  surface when the `SurfaceView` is detached.
- Render into a `SurfaceView`, never a `TextureView`.
- Let ExoPlayer handle audio focus. Keep the screen on only while video is playing.
- Recover from `ERROR_CODE_BEHIND_LIVE_WINDOW` silently: return to the live edge and prepare again,
  at most 3 times in 60 s; beyond that it counts as a failure of the address.
- Treat the end of a live stream as an interruption: reconnect, bounded per time window. A
  stream with a known end keeps its single retry.
- Recover a failing channel only through its own addresses (`RecoveryPolicy`): limited
  retries, then the next address, within an attempt budget. Never switch to another channel.

**Decoding and quality**

- Prefer hardware decoding. Use a `MediaCodecSelector` that orders
  hardware-accelerated decoders first, and enable decoder fallback so a failing
  hardware decoder falls back instead of erroring. No FFmpeg or other software
  decoder extensions.
- Preserve source quality. Never cap resolution or bitrate below what the display
  and decoder support. Adaptive streams may step down only when measured bandwidth requires it.
- Seed the bandwidth estimate from the last measured value, persisted in
  settings, so HD variants start immediately instead of ramping up from a low default.

**Memory and buffering**

- Configure `DefaultLoadControl` explicitly from the device's memory class and the
  stream type, never from library defaults. ExoPlayer's buffer is allocated on the
  Java heap, so its byte cap must fit alongside the UI and logos.
- Don't set `android:largeHeap`. The app must fit the standard heap.
- Logos:
  - Size each request to the slot it fills.
  - Give the memory and disk caches explicit caps.
  - Use `AsyncImage` only, never `SubcomposeAsyncImage` in lists.
  - Load nothing for off-screen items.
- Keep allocations out of hot paths. Give every lazy list a stable `key` and a
  `contentType`, keep collections in UI state immutable, and don't poll the player
  position for live streams.

**Channel switching**

- Update the channel banner immediately on a key press. Start loading only when
  presses settle, and cancel loads for channels the user skipped past.
- Don't preload neighbouring channels in v1; it costs memory and bandwidth.
  Revisit only with measurements.

**Metrics (local only)**

Debug builds show a metrics overlay over the picture (never over a full screen) and log to
Logcat, using Media3's `AnalyticsListener` / `PlaybackStatsListener`:

- Cold start to first video frame, also reported with `reportFullyDrawn()`.
- Channel-switch latency: key press to the first frame of the new channel.
- Rebuffer count and total rebuffer time.
- Dropped video frames.
- Active decoder name, video resolution and bitrate.

Release builds collect nothing. Budgets come from the Milestone 1 baseline on the
device and are kept in `docs/architecture.md`. A change that breaks a budget is not done.

## Design system

The interface is original, premium, minimalist and dark. Never imitate another
app's look or branding.

These colour tokens are the owner's brand, direction B (2026-12-10, `docs/brand.md`), with the
surfaces of the owner's design reference (2026-12-11, `docs/design.md` §2). Tune them
on the real TV, which shifts colours and crushes near-black tones. Contrast is measured
against `background` unless noted.

| Token | Value | Use | Contrast |
|---|---|---|---|
| `background` | `#170F19` | Dark plum base | — |
| `surface` | `#211825` | Opaque panels on the base | — |
| `surfaceRaised` | `#2E2233` | Controls at rest: buttons, keys, fields, a dialog's and the settings' rows | — |
| `surfaceFocused` | `#39273B` | A focused row or control, under its border | — |
| `card` | `#251A28` | A row at rest in a floating panel | — |
| `tile` | `#402E43` | The tile behind a channel's letter, later its logo | — |
| `panel` | `#170F19` at 96 % | Panels that float over live video: the channel panel, search, the banner | — |
| `dialog` | `#1D1320` | Dialogs and the error panel, over the dimmed picture | — |
| `dim` | black at 60 % | The picture behind a dialog or an error | — |
| `textPrimary` | `#FFFFFF` | Primary text | 18.8:1 |
| `textSecondary` | `#C8B9C2` | Secondary text | 10.0:1 (8.0:1 on `surfaceRaised`, 7.3:1 on `surfaceFocused`) |
| `accent` | `#E9B1A8` | Rose gold: focus, the playing channel, the chosen category, the primary action | 10.1:1 |
| `accentSoft` | `#F6CDD0` | Blush: the logo's second tone, a tile's letter, the pairing code. Never a second focus colour | 13.0:1 |
| `onAccent` | `#170F19` | Text on `accent` | 10.1:1 |
| `error` | `#FF6B6B` | Error text and icons | 6.8:1 |
| `outline` | `accent` at 45 % | The thin outline of a button at rest | — |

- **Restrained accent.** Use rose gold for the focus indicator, the
  playing-channel marker, the chosen category or section, the banner's channel number
  and a focused primary button. No other large accent fills.
- **Focus is the primary input.**
  - Every focusable element shows the same focused state: a 2 dp rose-gold border, a
    lighter fill (`surfaceFocused`) and tv-material's scale, kept at 1.02 (`FocusCard`).
  - Build every focusable element on `FocusCard`. It takes focus from the focus system
    (`onFocusChanged`); tv-material's own look misses focus that arrives as an element
    appears (`docs/design.md` §2).
  - The playing channel has its own marker. Never conflate focus with selection.
  - Each screen requests initial focus from a `LaunchedEffect` keyed to its
    loaded content.
  - Restore focus by channel key after Back or a refresh.
  - Overlays trap focus.
  - Rows let left/right escape at their ends.
  - A list of equal rows keeps its focused row in a fixed place and shows whole rows only
    (`RowSlots`).
  - Throttle the expensive response to a held key, not the key handler.
  - Details are in `compose/references/focus-navigation.md`.
- **Layout.** Use a 1920×1080 canvas. Keep essential content inside 48 dp
  horizontal and 27 dp vertical safe margins; video and backgrounds may bleed to the edges.
- **Typography.** Use the app's type scale, `ZumrosType` (Manrope; `docs/design.md` §2), and
  nothing smaller than its 12 sp caption. Check legibility on the TV at viewing distance
  (about 3 m).
- **Motion.** Use motion only where it serves a function: focus feedback and
  progress indicators. No decorative or looping animation, shimmer placeholders,
  parallax, crossfades between channels or auto-advancing carousels. Overlays
  appear and disappear without transitions unless a short fade measurably helps.
  Two exceptions, both at the owner's request and both read in the draw phase only:
  - The brand intro at launch (2026-12-10), played once in about a second while the app
    starts underneath, never looping and never waiting for the network (`docs/brand.md` §4).
  - The entrance of a floating panel or dialog (220 ms) and of the banner and top bar
    (180 ms): a short fade and slide, once, as the design reference asks (2026-12-11). They
    leave at once, so a press never waits. To be checked on the device for dropped frames.
- **Tokens only.** Colours, type, shapes and spacing live in `ui/theme`. No raw
  colour or dp literals anywhere else.

## Dependencies

This is the allowlist. Adding anything else needs the user's approval and a row
here with the reason. The full evaluation, including rejected candidates, is in
`docs/architecture.md`.

| Dependency | Purpose | From |
|---|---|---|
| `androidx.media3:media3-exoplayer` | Playback (mandatory) | M1 |
| `androidx.media3:media3-exoplayer-hls` | M3U8 / HLS streams | M1 |
| `androidx.media3:media3-datasource-okhttp` | Stream loading through the shared OkHttp client | M1 |
| `com.squareup.okhttp3:okhttp` | Playlist and EPG download; shared HTTP stack | M1 |
| Compose BOM: `ui`, `foundation`, `ui-tooling-preview` | UI | M1 |
| `androidx.tv:tv-material` | TV components with focus visuals | M1 |
| `androidx.activity:activity-compose` | Compose host | M1 |
| `androidx.lifecycle:lifecycle-runtime-compose`, `lifecycle-viewmodel-compose` | Lifecycle-aware collection, ViewModels | M1 |
| `androidx.datastore:datastore-preferences` | Settings, favorites, playlist metadata | M1 |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | Coroutines and `Dispatchers.Main`. Already transitive through lifecycle; declared because app code uses it directly | M1 |
| `io.coil-kt.coil3:coil-compose`, `coil-network-okhttp` | Channel logos | M2 |
| `androidx.profileinstaller:profileinstaller` | Installs baseline profiles | M5 |

Debug-only: `androidx.compose.ui:ui-tooling`, `com.squareup.leakcanary:leakcanary-android`.

**Backend (`server/`), added 2026-12-09.** No runtime dependency: routing, validation and
crypto use the Workers platform. Dev only: `wrangler`, `typescript`, `vitest`,
`@cloudflare/vitest-plugin`, `@cloudflare/workers-types`.

**Admin panel (`admin/`), added 2026-12-09.** Runtime: `react`, `react-dom`. Dev only:
`vite`, `@vitejs/plugin-react`, `typescript`, `vitest`, `jsdom`, `@testing-library/react`,
`@testing-library/dom`, `@testing-library/jest-dom`, `@testing-library/user-event`,
`@playwright/test`, `@types/react`, `@types/react-dom`, `@types/node`. No UI kit, router,
state or data-fetching library. Versions are pinned in each `package.json` with a lockfile.

Test-only:

- `junit`, `kotlinx-coroutines-test`, `com.squareup.okhttp3:mockwebserver`
- `androidx.test:runner`, `androidx.test.ext:junit`, `androidx.compose.ui:ui-test-junit4` (+ `ui-test-manifest`)
- From M5, in `:baselineprofile`: `androidx.benchmark:benchmark-macro-junit4`, `androidx.test.uiautomator:uiautomator`
- `androidx.media3:media3-test-utils` only if a player test needs it

**Not used**, overriding the skills' house defaults: Hilt/Dagger, Koin, Retrofit,
kotlinx.serialization, Room (see decision 6), Paging, Navigation Compose /
Navigation 3, phone Material 3, `material-icons-extended`, `media3-ui`,
`media3-session`, FFmpeg/decoder extensions, WorkManager, Leanback,
`tv-foundation` lazy lists, Firebase and all analytics or crash-reporting SDKs.

## Testing requirements

- **Test-first** (`android-testing`). No production code without a failing test
  first. A bug fix starts with a test that fails because of the bug.
- **JVM unit tests** (JUnit 4, `kotlinx-coroutines-test`, MockWebServer):
  - M3U and XMLTV parsers, using synthetic fixtures that cover malformed lines,
    BOM, CRLF, missing attributes, duplicates, oversized input and gzip.
  - Channel index, search, favorites, and channel up/down with wrap-around.
  - Repository error mapping, the download size limit and redirects.
  - `PlayerController` state mapping, and the load-control and codec-ordering decisions.
  - Pass `mainDispatcherRule.dispatcher` into `runTest` so both share one scheduler.
- **Instrumented tests on an Android TV emulator** (API 34, 1080p):
  - D-pad behaviour with `performKeyInput` + `assertIsFocused()`: initial focus,
    channel up/down keys, focus restoration by key, overlay focus traps.
  - Use the Compose v2 test APIs and semantics-first selectors. Click-only tests
    don't count for TV UI.
  - The drawn focus is read from the screen's pixels (`FocusVisualTest`); a new kind of
    focusable element gets a case there.
- **Launcher check** on a phone and an Android TV emulator (API 34), for the debug and the
  release build (`tools/launcher/check.sh`): the launcher entries the device itself lists, a
  start from the launcher's own list of apps, a second start, and cold starts through each
  launcher category. No debug tool may be a launcher entry.
- **On the MITV-AXTU0**, every milestone:
  - Cold start, channel-switch latency, rebuffering and dropped frames, recorded
    in `docs/architecture.md`.
  - A 30-minute playback soak with stable memory (`dumpsys meminfo`) and a clean LeakCanary.
- **From Milestone 5**: Macrobenchmark for startup, channel switching and list
  scrolling, plus generated baseline profiles.
- **Backend and panel** (`docs/testing.md`): every API route in `workerd` with a local D1,
  including authorization of every admin route and secret exposure; the panel's pages with
  Vitest and in Chromium at phone and desktop sizes; the 11-step scenario against a local
  Worker with the app's own client code (`LiveServerScenarioTest`).
- Screenshot tests are deferred until the design system stabilises.
- Never skip, disable or delete a test to get a green build. Report any test
  level that was not run, and why.

## Development rules

- This file overrides the skills' house defaults. Where a skill uses Hilt
  (`hiltViewModel()`), Retrofit, Room or Paging, use this project's choices instead.
- Read `android-dev` and the relevant specialised skill before writing code in its area.
- **Minimal dependencies**: only the allowlist above, declared in the version
  catalog `gradle/libs.versions.toml`. No KSP or kapt unless an approved dependency needs it.
- **No secrets in git.** Keystores and signing configs stay out of the repository.
- All user-facing text lives in `strings.xml`.
- Comments explain only a non-obvious *why* (`android-dev`).
- Verify UI changes by driving them with the D-pad, on a TV emulator and on the
  device (`adb shell input keyevent KEYCODE_DPAD_DOWN`), never by touch.
- The device is reached with adb over the network from the user's computer.
  Cloud sessions can't reach it.
- Make small, focused commits with imperative subjects. Never commit build
  outputs or IDE files. Work on the branch assigned to the session and never
  force-push shared branches.

## Agent skills

`.claude/skills/` holds 21 skills from
[rcosteira79/android-skills](https://github.com/rcosteira79/android-skills)
v5.9.0 (MIT). Credits are in `.claude/skills/ANDROID_SKILLS_ATTRIBUTION.md` and
`.claude/skills/LICENSE-android-skills`.

- **Naming.** They are installed as project skills, so they load under bare names.
  Where a skill says `android-skills:compose`, load `compose`.
- **Relevant skills:**
  - `android-dev` (load it first), `compose`, `kotlin-coroutines`, `kotlin-flows`
  - `datastore`, `coil-compose`, `android-data-layer` (error model only)
  - `android-testing`, `android-debugging`, `gradle-build-performance`
- **Key references:** `compose/references/focus-navigation.md`, `lists-scrolling.md` and `performance.md`.
- **Not relevant to this project's choices:**
  - `koin`, `android-retrofit` and `paging`.
  - `kmp-boundaries` and `kmp-ktor`.
  - `rxjava-migration` and `pdf-annotations`.
  - `modularization` (single module) and `android-gradle-logic` (no convention plugins).
  - `android-ux`, which targets phones; for TV, this file wins.
- **Don't edit files under `.claude/skills/`.** They are vendored upstream copies.

## Commands

This container has no Android SDK and cannot reach Google Maven, so Android
builds run in GitHub Actions (`.github/workflows/android.yml`). The backend and panel
build and test here with Node 22. Locally, with JDK 21 and an Android SDK (platform 37.2):

```bash
./gradlew testDebugUnitTest          # JVM unit tests
./gradlew lintDebug                  # Android lint (abortOnError)
./gradlew assembleDebug              # debug APK
./gradlew assembleRelease            # R8-minified, unsigned
./gradlew connectedDebugAndroidTest  # D-pad and playback tests; API 34 TV emulator, 1080p
tools/generate-test-streams.sh       # regenerate the debug-only test channels
cd server && npm ci && npm test      # Worker tests (workerd, local D1); npm run typecheck
cd admin && npm ci && npm test       # panel tests; npm run build; npm run e2e (Playwright)
cd server && npm run test:deploy     # the deploy script: copy, migrations, restore, keys
tools/integration/local-server.sh start|stop   # local Worker with throwaway secrets
node tools/rehearsal/rehearse.mjs    # going live, going back and restoring, on made-up data
tools/rehearsal/apps.sh released-app-new-server|new-app-older-server   # needs the Android SDK
tools/release/key-scope.sh           # where the workflows let the release key reach; key-scope-test.sh tests it
tools/release/release-checks-test.sh # tests the publishing workflow's checks against a stand-in for GitHub
tools/release/update-manifest-test.sh # tests the manifest the workflow writes and the app reads
tools/launcher/check.sh phone|tv out debug.apk release.apk   # launcher entries and real starts; adb with one emulator
tools/launcher/check-test.sh         # the launcher check's own logic against a stand-in adb
```

CI uploads the debug APK as `zumros-tv-debug-apk`, and the release APK, bundle and R8
mapping, unsigned, as `zumros-tv-release-unsigned`; no CI job holds the release key, and a
signed release comes only from the publishing workflow (`docs/release.md`). On failure it turns compile, lint and test errors into run
annotations (`.github/scripts/annotate-gradle-failure.sh`).

The pure-Kotlin `core/` package has no Android imports, so its tests also run on
a plain JVM. Keep it that way.
