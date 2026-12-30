# Testing ZUMROS TV

What is tested, how to run it, and what is **not** tested. The backend, panel, JVM and
instrumented counts are from the runs of 2026-12-27.

## 1. Test levels

| Level | Where | Runs | Count |
|---|---|---|---|
| Android JVM unit tests | `app/src/test` | `./gradlew testDebugUnitTest` | 935, and the live scenario below |
| Android lint | `app/` | `./gradlew lintDebug` (`abortOnError`) | — |
| Android instrumented tests: D-pad focus, the drawn focus, playback of the test channels, of a signed stream and behind a speech service, voice typing over Android's own binding (`SpeechDictationTest`, against a service that hears a script), Keystore storage, phone layout, launch entry, the update screen and the system's view of a package | `app/src/androidTest` | `./gradlew connectedDebugAndroidTest` on an API 34 Android TV emulator at 1080p | 218 |
| The update's package and signature checks on Android 9 to 13 (`OtaPackageFactsTest`) | `app/src/androidTest/.../update` | workflow "Update checks on Android 9 to 13", on phone emulators of API 28 to 33, when the updater changes | 10 on each |
| Launcher check: the launcher entries and real starts of the debug and the release build | `tools/launcher` | workflow "Launcher check", on a phone, an Android TV and a Google TV emulator (§5) | 42 checks on the phone, 40 on each TV |
| The launcher check's own logic: opening the list of all apps when the launcher answers at once, late, never or hangs, and the counts | `tools/launcher/check-test.sh`, against a stand-in adb with its own clock (§5) | workflow "Launcher check", in a job without an emulator, whenever the check runs | 12 cases, each told three times |
| Launcher drill: the phone check's wait against Google's launcher frozen for 40 s, and what Android 14 does with one frozen for 150 s, with the check's real 120 s limit; the ways a drill ends | `tools/launcher/drill.sh` (§5.1) | workflow "Launcher drill", or "Launcher check" with "drill" ticked, started by hand only, on a phone emulator | a probe, 2 scenarios, 3 controls, 4 rehearsals, the end |
| The drill's own logic: where it refuses to run, the ways to freeze, its judges, the check's limit, every way out, a cancelled run | `tools/launcher/drill-test.sh`, against a stand-in emulator with its own clock (§5.1) | workflow "Launcher drill", in a job before the emulator's | 63 cases, 59 judgements, the state rules |
| Backend: every route against a local D1 inside `workerd`, rooms with their Durable Object and WebSockets | `server/test` | `cd server && npm test` | 234 in 18 files |
| Admin panel: components and pages (Vitest, Testing Library, jsdom) | `admin/src/test` | `cd admin && npm test` | 159 in 16 files |
| Admin panel end to end: the built panel in Chromium at phone (375×812, touch) and desktop (1440×900) sizes, against a faked API | `admin/e2e` | `cd admin && npm run e2e` | 52 |
| Watch Party with two phones: two browsers against the real Worker, from the friend code to the closed room, with a lost connection between | `admin/e2e-live` | `cd admin && npm run e2e:live`, CI job "Watch Party" | 1 walk |
| The integration scenario, the app's client code against the real Worker | `app/src/test/.../LiveServerScenarioTest.kt` | CI job "Live scenario" (§3) | 1 scenario, 14 steps |
| Secret scan, dependency audit | `.github/scripts/scan-secrets.sh`, `npm audit` | every push | — |
| The release key's reach: where the workflows let the key's secrets go, the token's permissions, the triggers | `tools/release/key-scope.sh` and its test `key-scope-test.sh`, on altered copies of the workflows | every push, in the secret-scan job, and in the publishing workflow | 43 checks |
| Signing rehearsal: the publishing workflow's signing step on the real unsigned release APK, with the real build tools and a key made for the job and deleted with it, checked as a release is | `tools/release/sign-release.sh`, `verify-release.sh` | every push, job "Signing rehearsal" in `android.yml` | 1 job |
| Update manifest script: the manifest the app reads, from the build tools' reports of the APK; refusals | `tools/release/update-manifest-test.sh` | every push, in the secret-scan job, and in the publishing workflow | 23 checks |
| Release checks: the tag against its source and GitHub's own tag, the versions published before (read again before publishing), the pinned release certificate, the manifest's signature, the signing step and its search for the key, the draft's notes, target and files, publishing as the latest and back to a draft, deleting only a failed run's own draft | `tools/release/release-checks-test.sh`, against a stand-in for GitHub, with a throwaway key | every push, in the secret-scan job, and in the publishing workflow | 160 checks |
| Deploy script: the copy before a deploy and the ways it can go wrong, the trial of the migrations, a restore and what must not come back with it, keys made once and never replaced or printed, order, stops on any failure and in the build of another project, where the real wrangler's own commands stop too | `server/scripts/deploy.test.mjs`, `restore.test.mjs` (`npm run test:deploy`), against a stand-in for wrangler with real SQLite files | every push, in the backend job, on Node 22 and on Cloudflare's 24 | 52 tests |
| Rehearsal: from the live version to this one, back, forward, an accident and the restore, with the real deploy script, the real Worker and D1's own engine (`docs/operations.md` §5) | `tools/rehearsal/rehearse.mjs` | every push | 168 checks |
| What a rehearsal on Cloudflare may touch, that it notices when it is not apart from the live project, that the folder given to the dashboard holds nothing to deploy, how it compares a restored database with its copy, and what it says at its end | `tools/rehearsal/guard.test.mjs`, `apart.test.mjs`, `tables.test.mjs`, `report.test.mjs` | every push | 35 tests |
| The released app's client code against this server, and this app's against the older server | `tools/rehearsal/apps.sh` | every push | 1 scenario each |
| UI showcase: screenshots of the real app driven by key events | `tools/showcase` | workflow "UI showcase" | 82 shots |

CI runs all of it on every push to a branch (`.github/workflows/android.yml`,
`backend-web.yml`, `ui-showcase.yml`); the launcher check runs when the manifest, the icons,
the build file or its own script change (`launcher-check.yml`), and the update's checks on
Android 9 to 13 when the updater changes (`ota-compat.yml`). The launcher drill runs only when
started by hand (`launcher-drill.yml`, also called by `launcher-check.yml`). The emulators exist only in
CI: the cloud sessions that wrote this code cannot run one, so instrumented tests, the
showcase and the launcher check run there only. The backend and panel tests also run in a
plain container with Node 22.

All test data is synthetic: addresses on `example.com` and `.invalid`, test patterns made
by `tools/generate-test-streams.sh`, accounts and passwords made up per run. No real
playlist, stream or credential is used anywhere.

## 2. What each suite covers

**Android unit tests** (JUnit 4, `kotlinx-coroutines-test`, MockWebServer): M3U and XMLTV
parsing with malformed input; the channel index, search, favorites, numbering and zapping;
the lineup store and its merge; stream recovery (`RecoveryPolicy`, `PlayerController`);
the API client against a mock server (every error code, cleartext refusal, size limits);
sign-in, catalog, sync and revocation in `AccountRepository`; the encrypted account file;
the lineup and settings document merges; `MainViewModel` with fakes for sign-in, the
empty state, source removal, sync, history, device codes and playback held behind an update;
and the in-app update: the release and its manifest (a release signed with another key than
the installed app's is never offered), the bounded download, the checks on the package, its
directory, and the flow from the check to Android's installer, with TEKRAR DENE asking the
release again first, a withdrawn release letting the app go, and an update put off for 6 hours
only after the same failure again; the manifest's signature (`ManifestSignatureTest`); and
GitHub's `403` and `429` limit answers read as unreachable, never as up to date
(`UpdateRateLimitTest`, `docs/release.md` §8).

**Instrumented tests** (Compose UI test v2 APIs, `performKeyInput`, semantics-first):
- `TvFocusTest` (21): the playing picture and what comes over it: channel up/down, the
  banner and its time, the logo and the clock, the error panel, the OK press that opens the
  channel panel, and that what debug builds draw stays off every full screen.
- `ChannelPanelFocusTest` (24): the floating panel: initial focus on the playing channel,
  the playing marker apart from focus, whole rows with the focused row in a fixed place,
  the categories inside the panel, Search and Settings, focus restored by channel key.
- `ChannelManagementFocusTest` (22): a channel's dialog (favorite, hide, move, number,
  backups, information), its number keys, search on the panel's own keys.
- `SettingsFocusTest` (15): the sections and rows of Settings, each setting changed with OK.
- `AccountScreensFocusTest` (20): sign-in, pairing, the connection screen and the sources.
- `FocusVisualTest` (10): the focus border is really drawn, read from the screen's pixels: on
  a card, a button, a tab and a checkbox, focused once on screen or as they appear, and on
  one that cannot be pressed; the large primary button fills with rose gold only when focused.
- `BrandSplashTest` (2): the brand intro plays once and leaves.
- `WatchPartyTest` (31): Watch Party with the D-pad: focus on every page, invitations and
  requests, the room's chat and phrases, a message said into the remote and read whole before it
  is sent, the way out, and its colours only while in a room.
- `PhoneLayoutTest` (18): the touch layout (video on top at 16:9, taps, swipes, long-press,
  move buttons, the panel in landscape). The TV emulator has no phone-sized window, so the
  test draws a 411×891 dp box at density 1 inside it and touches that. **It is not a run on
  a phone or a phone emulator.**
- `LaunchEntryTest` (5): the package's launcher entries as the system resolves them:
  `MainActivity` for a phone's app drawer, for the TV home screen and for Settings, and no
  entry of a debug tool.
- `TestChannelsPlaybackTest`: the bundled test channels really play through Media3.
- `SignedHlsPlaybackTest` (3): an address a broadcaster signs, through the real Media3 player
  and the controller, from a local stand-in for a CDN that refuses every request without a
  valid signature and writes it into the addresses inside its playlists: it plays with the
  signature on the master, the 1080p variant and every segment; an expired one is renewed;
  a refused fresh one fails as refused. **It shows nothing about a real broadcaster's CDN.**
- `KeystoreAccountStoreTest`: the account file round-trips through the Android Keystore
  and is unreadable without its key.
- `UpdateScreenTest` (18): the mandatory update with the D-pad: GÜNCELLE focused at first,
  the progress while the button keeps focus, each step and failure, TEKRAR DENE and the check
  it starts, the release that could not be asked, the way on where the device cannot install
  and after the same failure again (with its note), none after a package that failed its
  checks, the app below without focus, keys or reading, focus back where it was, and Back.
- `OtaPackageFactsTest` (10): how the system describes the installed app and a package file,
  a package signed with the app's key passing the checks, the manifest's signature verified
  with the installed app's certificate, and that only a package in the update directory gets
  an installer request. It also runs on Android 9 to 13 (§1). **No test opens Android's
  installer or its "install unknown apps" setting.**

**Backend** (Vitest with `@cloudflare/vitest-plugin`, migrations applied fresh per file):
authentication (setup, prelogin without username probing, both clients, codes, invites,
resets, logout, expiry), authorization of every `/admin/*` route for a `user`, source
permissions and the catalog, the administrator's access to another account and its record
(`admin-access.test.ts`: every route, an access that cannot be recorded, the log's own limit),
input validation, secret exposure (no admin response but the one that reveals a source, and no
audit entry, event or error, contains an address, password, token, code or key), revocation,
every rate limit, the source test's address checks, and the scenario of §3 inside
`workerd` (`server/test/integration.test.ts`).

**Admin panel and Watch Party's pages:** every page against a faked API: sign-in, with a code
too, setup, invites, sources (add, edit, test, reload, delete), the old shared sources, users,
an account opened by the administrator, devices, diagnostics, audit, friends, rooms, the room's chat and its lost connection; layouts that fit
a phone screen; and that the built page has no inline script or style (the CSP forbids
them). The tests read the panel's Turkish texts as a person would. Since the translation
(2026-12-11) the browser tests also fail on a button label cut short, a card label on two
lines and cards with no gap between them, and check that the built page is declared
Turkish; `app-strings.test.ts` holds the app's pairing sentence to the panel's own names
for its page and section, and `api.test.ts` reads the server's list of error codes and
fails on one the panel has no Turkish sentence for.

## 3. The integration scenario

Two tests walk it, step by step as their own comments number the steps:
`server/test/integration.test.ts` over HTTP inside `workerd`, steps 1 to 11, and
`LiveServerScenarioTest` with the app's own client code over HTTP, steps 1 to 14.

| Step | What is checked |
|---|---|
| 1 | Yiğit, the administrator, signs in |
| 2, 3 | Yiğit adds an own source; Zümra does not get it |
| 4, 5 | Zümra signs in and adds an own source; the phone's next sync brings it |
| 6 | Neither reaches the other's source through its own routes, and none is copied; a user gets `403` from the administrator's routes, which open an account with a record (`admin-access.test.ts`) |
| 7, 8 | The phone and the TV hold the same catalog; the TV signs in with a code from the phone, and a favorite and the active source follow |
| 9, 10 | A source turned off leaves both devices at their next sync |
| 11 | A revoked TV gets `401` and deletes its token and its encrypted account file; the phone stays |
| 12 | A new TV pairs with nothing typed on it |
| 13 | Friends by code and a yes, a room by invitation only, a channel by its name, chat and a reaction; an address in the chat is refused |
| 14 | A TV revoked while in the room is out at once; a closed room ends for everyone |

`LiveServerScenarioTest` needs a running Worker. CI's "Live scenario" job starts one with
`tools/integration/local-server.sh` (empty local D1, throwaway secrets) and runs
`./gradlew testDebugUnitTest --tests '*LiveServerScenarioTest*'`; other unit test runs
leave it out. To run it on your own computer (Node 22, JDK 21, Android SDK):

```bash
npm ci --prefix admin && npm run build --prefix admin && npm ci --prefix server
eval "$(tools/integration/local-server.sh start | sed 's/^/export /')"
./gradlew testDebugUnitTest --tests '*LiveServerScenarioTest*'
tools/integration/local-server.sh stop
```

## 4. The UI showcase

`.github/workflows/ui-showcase.yml` builds a debug APK pointed at a local Worker, creates
the two accounts with random passwords (`tools/showcase/provision.py`), and drives the app
on a 1080p TV emulator with remote-control key events (`tools/showcase/capture.sh`): the
brand intro (slowed with the system's animation scale for that one shot), sign-in,
a refused password, the empty state, the administrator sharing a source, playback with the
banner, the channel panel and its categories, every error, a channel's dialog, favorites,
search, Settings, the sources and a restart. Screenshots and a contact sheet are the
`zumros-tv-ui-showcase` artifact; each shot is marked "ok" only when the script confirmed
the state on screen. `docs/ui-showcase.md` holds the shots of one run, named there.

Shots 61 to 81 are Watch Party: Zümra's TV, and Yiğit on the phone's web page, played by
`tools/showcase/friend.mjs` over the same API and WebSocket as the page. Shot 78 is Android's
own question for the microphone; in 79 to 81 a speech service of the debug build's own hears a
script, as an emulator has no microphone (`ScriptedSpeechService`). Started by hand with
**shrunk** ticked, the workflow drives the release build type instead, shrunk by R8 as the
published APK is (`tools/showcase/shrunk.init.gradle`).

Shots 48 to 52 are the release build's way in, which a release APK cannot show there because
it refuses the local Worker's plain http. The debug build is started with `--ez pairing true`
(`PairingMode.kt`; release builds never read it) and then signs in as they do: it shows a
code, the script approves it for Zümra's account as the panel's Cihazlar page would
(`provision.py approve-pairing`), and the TV opens by itself. Then the emulator's network is
turned off for a first start without one, the connection screen, and turned on again.

Shots 53 to 58 are the mandatory update screen, which only a release build reaches, and only
when a newer release is published. The debug build shows each state as a preview
(`--es update_preview <state>`, `UpdatePreview.kt`; release builds never read it): the
update on offer, a download at 41 %, a failed download, a cancelled installation, and a
device that cannot install, then with focus on going on without the update. They show the
screen, not a real download or Android's installer.

A green run does not say the screens look right: every shot is looked at, one by one.

## 5. The launcher check

`.github/workflows/launcher-check.yml` starts three API 34 emulators, a phone (Pixel 6
screen, Google's launcher), an Android TV and a Google TV at 1080p, and runs
`tools/launcher/check.sh` on each with the debug and the release APK. Per build it checks:

- what the device itself lists: one `LAUNCHER` and one `LEANBACK_LAUNCHER` entry, both
  `MainActivity`, no other activity answering `MAIN`, and `MainActivity` for `INFO`;
- the launcher's own list of apps: one icon or tile named ZUMROS TV, none named Leaks;
- a start from that list (a tap on the phone, the remote's OK on the TV), the first screen
  (the sign-in form in the debug build, the pairing screen in the release build), a second
  start that returns to the same activity in the same process, and cold starts through each
  launcher category;
- on the phone, that the icon can be dragged to the home screen and opens the app from there;
- that the app did not crash.

`tools/launcher/ui.py` reads the launcher's UI dumps. A step is "ok" only when the dump
shows it happened: the list of apps by its own view, the icon inside that list.

Opening the phone's list of all apps waits for the launcher. On the phone emulator Google's
launcher ignored the swipe, the all-apps intent and the key for about half a minute after the
debug build's install, longer than one round of the three (runs 49911469224 and 50046993321).
The check tries the three again, 5 s apart, until the list opens, which is the sign that the
launcher is ready, and starts no try after 120 s. A list that has not opened by then fails the
check as "the list did not open within 120 s"; the log names the tries, the seconds, the
activity in front and the texts on screen, and the screens of the first and the last round are
kept in the artifact as `phone-list-not-opened-<n>.png`. A wait that ended with the list open is
logged and noted on the run. When the system asks whether to wait for another app that hangs,
such as the launcher after boot, the check presses Wait, as its user would; a question about
ZUMROS TV is never answered and fails the check at once as "ZUMROS TV is not responding". The
counts themselves are unchanged.

`tools/launcher/check-test.sh` tests that logic without a device: `check.sh`'s functions run
against a stand-in adb that plays the phone's launcher, on a clock that moves only when the
check waits or reads the screen. Its 12 cases are a launcher that answers at once, after 10 to
110 s, too late or never; one that hangs; a question about ZUMROS TV; UI dumps that fail; two
icons; and LeakCanary's entry. Each is told three times, the third on a slowed machine, and the
three must match line for line. It runs in its own job of the launcher check's workflow, and
locally with bash and Python 3. Against copies of `check.sh` with a fault put in (no time limit,
a 30 s limit, one round, Wait pressed for ZUMROS TV, no Wait, the real clock) it fails.

Both APKs are built with a server address that does not exist, so the run never reaches the
owner's backend, and the release APK is signed with a key made in the run and thrown away.
The launcher screenshots in `docs/screenshots/launcher/` come from the run on commit
0b9bee1 (2026-12-11), in which every check passed. They show the emulators' launchers,
**not** the Mi Stick's home screen or a real phone:

| File | Shows |
|---|---|
| `phone-home.png` | Google's launcher on the phone emulator (1080×2400). The check dragged the icon from the list of apps to the home screen; the launcher's own suggestion in the dock shows it too |
| `phone-app-drawer.png` | The same launcher's list of all apps: one ZUMROS TV icon, and no icon of a debug tool |
| `tv-apps-google-tv.png` | The Google TV emulator's "Your apps" (1920×1080): the app's banner as a tile, focused |
| `tv-apps-android-tv.png` | The Android TV emulator's "Installed Apps": the banner as a tile, focused, with the app's name |

### 5.1 The launcher drill

In every run of the check the phone's list opened within its first three tries, so its wait
for a launcher that does not answer had never run against one. `tools/launcher/drill.sh`
makes that happen, on purpose and only when started by hand: Actions, Launcher drill, Run
workflow (`.github/workflows/launcher-drill.yml`), or Actions, Launcher check, Run workflow with
"drill" ticked, which runs the drill and not the check. The second also works from a branch, for
GitHub starts a workflow by hand only once it is on the default branch; a push to
`tools/launcher` runs the check as before and shows the drill's job as skipped.

On the phone check's emulator (API 34, Pixel 6 screen, Google's launcher) the drill stops the
launcher's process with SIGSTOP and continues it with SIGCONT, as a process that hangs and comes
back, and calls the check's own function, `phone_open_drawer` from `check.sh`, with its 120 s
limit and the real clock. Nothing in `check.sh` is changed or shortened, and the drill stops
before any freeze when the limit, as `check.sh` writes it or as it runs, is not 120 s.

The launcher it freezes is the app in front on the home screen, the one the check talks to, and
it must be a home app. What the HOME intent resolves to is not enough: on this emulator it is
Google's setup app, a cached process that a stop does not hold. The first run on the emulator
(50655492635) froze that app; its probe found the process not held and stopped the drill
without forcing anything, and the stand-in below now plays that emulator.

Each step comes after the launcher has shown that it opens its list at once:

| Step | Freeze | Passes when |
|---|---|---|
| Probe | 60 s | asked for its list with the check's own swipe while frozen, the launcher does not show it; it is held (`T` in `/proc/<pid>/stat`) until the drill continues it, then runs again as the same process. A probe that fails stops the drill, with nothing forced (exit 3) |
| S40 | 40 s | the launcher is held until its time and then runs again as the same process; the check's wait engaged (it pressed Wait for the launcher, tried the three ways again, or tried more than 3 times), the list opened 40 to 120 s after the freeze, and the check's log says so |
| S150 | 150 s | what Android 14 does with a launcher that stays frozen: it finds it not responding (`am_anr`) and asks whether to wait; the check presses Wait, each time in its log. Android asks again about 5 s after a Wait, and the check begins its next try with a Home key about 5 s after it: when the question is back first, the Home key closes it, which ends the frozen process (`am_kill`, "user request after error", from 0.5 s before a Home key to 2 s after it; AOSP: `AppNotRespondingDialog`, `BaseErrorDialog`); when not, the check finds the question again and presses Wait again. A new launcher process then opens the list, after that end and before the check's limit; the drill's timer comes at 150 s and finds nothing left of the frozen process |
| Controls | — | the baseline judged as S40, S40 judged as S150 and S150 judged as S40 are all rejected |
| Rehearsals | 60 s, 10 s | the ways a drill ends, on this emulator: a drill of its own freezes the launcher and is stopped by SIGINT, by SIGTERM or by an error, and its exit trap thaws the launcher at once, says so, and leaves the launcher running; killed outright (SIGKILL), nothing thaws the launcher until the emulator's own timer does, 25 to 33 s after the freeze's time. No timer is left after any of them, and the list opens at once after each |
| End | — | nothing the drill froze is held, and the launcher runs |

S150 judges Android's behaviour and not the check's 120 s limit, because Android acts first.
Which comes first after a Wait, Android's question or the check's Home key, is a matter of tens
of milliseconds: in the second run on the emulator (50657018831) the first Home key after a Wait
ended the launcher, 19 s into S150; in the third (51176119388) Android found the launcher not
responding 8 s in, the check pressed Wait five times, each Home key came 5.02 to 5.03 s after its
Wait, and the fifth ended the launcher, 92 s in; a new process opened the list at 99.8 s. About
six such rounds fit in the check's 120 s. Should Android's question come late every time, the
check would reach its limit with the launcher still frozen, and S150 would fail; it has not
happened on the emulator yet. The check's limit itself is tested against the stand-in only
(below), where Android can be made to leave the launcher frozen; on the emulator it has not been
reached.

The second run also found two faults of the drill's own, now fixed: right after its SIGCONT the
launcher was still traced (`t`) for a moment, so S40 could not see it running and left the
emulator's timer armed, and that timer went off 9 s into S150. The drill now reads the state
again each second, for up to 10 s, before it judges a thawed launcher or disarms its timer, and
it freezes nothing while anything it froze earlier is held or an earlier freeze's timer is
armed. It also reads Android's events on the device's own clock (`logcat -v epoch`), matched to
its own clock by a mark it writes to the log.

Root first: `su 0` on the emulator, else adbd as root. Without root it tries Android's own
freezer (`am freeze --sticky`), and keeps it only if the probe shows that it holds the
launcher as a stop does and its flag can be read; with neither it freezes nothing and stops
(exit 3).

How it stays on the emulator, and how every freeze ends:

- It runs only on a runner that GitHub hosts (`GITHUB_ACTIONS`, `RUNNER_ENVIRONMENT` set to
  `github-hosted`, `CI`), with exactly one device attached, named `emulator-<port>`, ready,
  and saying that it is an emulator (`ro.boot.qemu` 1, hardware `ranchu` or `goldfish`).
  Anything else, such as a phone, a TV, the Mi Stick, a second device or a computer, is refused
  before any command is sent to it (exit 2); only a device whose serial is an emulator's is
  first asked, with `getprop`, whether it is one. Every later command names that serial.
- The drill's own timer thaws the launcher at the freeze's time, whatever the check is doing.
  Its exit trap thaws it at once after an error, or on INT, TERM or HUP. Before each freeze it
  leaves a timer on the emulator that thaws the launcher 30 s after the freeze's time, in case
  the drill is killed outright; it disarms that timer only once it has seen the launcher run
  again. The rehearsals above try each of these on the emulator.
- A cancelled run is another matter. GitHub's runner sends its SIGINT to the step's own process
  alone (`actions/runner`, `ProcessInvoker`), here the emulator action's, which exits on it; the
  drill is not told. It runs on without its output until it dies on a line it cannot write
  (bash then runs its exit trap, which thaws the launcher before its own line fails), or until
  the job's end kills it. So a step that runs only after a cancel, `drill.sh --after-cancel`,
  reads the drill's record of what it froze (`launcher-drill/state`, kept before each freeze),
  stops every process left of the drill, thaws what it froze, removes its timers from the
  emulator, and checks that nothing is held and no timer is left. It goes through the same
  gates first; with no emulator left it sends nothing. Its result is in the run's summary.
  Two runs on the emulator were cancelled on purpose. In 51179451104, 44 s into S150, the
  frozen process was already gone. In 51181434303, 2 s into S40, the launcher was held (`T`) and
  the drill's own thaw had not come. In both the step stopped what was left of the drill, whose
  own cleanup had not run, found nothing held and no timer left; in the second it thawed the
  launcher itself.
- The emulator starts without a snapshot and goes with the runner. Nothing is built or
  installed, no secret is used, and the job's token can only read.

The artifact `zumros-tv-launcher-drill` holds `results.tsv` (also in the run's summary), every
adb command the check sent with its times (`adb-trace.tsv`), the drill's record (`state`), and
per call the check's log, its steps timed from the freeze (`story.txt`), the kept screens and UI
dumps, the thaw's record, Android's events about the launcher on the device's clock
(`events.txt`) and on the drill's (`android.txt`), and an excerpt of Android's log.

`tools/launcher/drill-test.sh` tests the drill's logic without a device: `drill.sh`, with
`check.sh`'s functions, runs against a stand-in emulator whose launcher can be stopped and
continued, on a clock that moves only when the drill or the check waits or reads the screen. The
stand-in plays what Android 14 does with a frozen launcher, as the emulator showed it: a touch
of its window waits up to 30 s, Android logs that it does not respond and asks whether to wait,
Wait makes it ask again 5 s later, and the Home key ends it; continued after that, it is traced
for a moment. Its 63 cases: where the drill must refuse, and that it then sends nothing; su,
adbd as root and Android's freezer; a freezer that holds nothing or cannot be read, and a stop
that does not take; the main story, told three times, the third on a slowed machine; an app in
front that is not a home app, or none; a stopped process that is not the window in front; a
launcher that ignores the all-apps intent, hangs after boot, never answers, dies, never comes
back, or stays traced; Android that never asks, never asks again, or ends the launcher at Wait;
a device clock that differs; slow UI dumps and Home keys; screenshots that are not pictures; a
late timer; a changed limit, and the check's limit when Android leaves the launcher frozen; a
timer the emulator does not start, cannot list, never runs, or runs late or early; a timer left
armed by one freeze before the next; INT, TERM and HUP, also while a rehearsal holds the
launcher; SIGKILL, after which only the emulator's timer thaws the launcher; a cancelled run,
played as the runner plays it (the process that reads the drill's output exits), with the drill
dying on its next line, stuck, or in a rehearsal, and the step after it alone: no record,
nothing frozen, no device or one not ready, a runner or a device it must refuse, a record or
timers it cannot read, a recorded process that is no longer the drill's, and processes of the
drill that take a moment to go after SIGKILL, or longer than the step waits. Its 59 judgements
test the judges at the ends of their windows. The rules that read a process's state are tested
too, and that a rehearsal's drill takes SIGINT even when the drill itself was started with
SIGINT ignored, as a shell starts what it runs in the background. Two cases run on the real
clock. It runs in the drill's workflow, in a job before the emulator's, and locally with bash
and Python 3.

It failed against each of 101 copies of `drill.sh` with one fault put in, in the cases meant to
catch it: a gate that lets a runner, a device or a changed limit through; a freeze without the
emulator's timer or with a later one, or with one from an earlier freeze still armed; a thaw or
a cleanup that continues nothing, or disarms a timer it has not seen the launcher outrun; a
state that cannot be read taken for held, running or gone, or a traced one for running; looser
judges or windows, in each of S150's checks; other freeze times; a lost exit trap, exit status
or trap output; a rehearsal that is skipped or not stopped, or whose drill cannot take SIGINT;
the emulator's timer allowed at any time after a kill; events read on the wrong clock or of
other processes; the check's limit or its last try misread from its log or its commands;
commands sent without the emulator's serial; and a step after a cancel that stops nothing, or a
process that is not the drill's, does not wait for what it stopped to go, skips a gate, trusts
the drill's record, or takes timers it cannot list for none, or a record not kept before a
freeze.

## 6. Security checks

- `scan-secrets.sh` on every push (`docs/security.md` §8).
- `npm audit --audit-level=high` for the Worker and (production dependencies) the panel.
- The backend's secret-exposure and authorization tests (§2).
- Android lint, including its security checks, with `abortOnError`.

## 7. Not tested yet

Watch Party has run only against a local Worker: with two browsers (`admin/e2e-live`, Chromium
at an iPhone's size, which is not Safari), with the app's own client
(`LiveServerScenarioTest`) and on the TV emulator (`WatchPartyTest`, the showcase). Never on an
iPhone, on the Mi Stick or on the deployed Worker.

These need the owner's hardware or accounts; nothing may be described as tested on them
until it has been.

| Not tested | Why | How the owner checks |
|---|---|---|
| Anything on the Xiaomi Mi Stick (MITV-AXTU0) | Cloud sessions cannot reach the device | Install the APK (`docs/release.md` §4); go through §8 |
| Any real phone | CI has emulators only. The phone emulator runs the launcher check (§5): the icon, the starts and the first screen. The touch layout is tested inside the TV emulator's window (`PhoneLayoutTest`) | Install the same APK on an Android phone; open it from its icon |
| A real, authorized stream | No real stream may be used in tests | Add your own source in the panel and watch it |
| A channel a broadcaster signs (ATV, `docs/channel-management.md` §1) against the real services and CDN | The build machine cannot reach them, and no real address may be in the repository | §8, "A signed channel" |
| An in-app update from a real release: the download, Android's setting and installer, the data kept, putting it off | It needs a release above v0.2.0, the first one; no test opens Android's installer | `docs/release.md` §8, "On the Mi Stick" |
| The release environment's rules | The workflow published v0.2.0, but the environment's settings cannot be read from the cloud sessions | `docs/release.md` §3 and §8 |
| The deployed Worker together with the app on a device | The owner deployed it on 2026-12-10; no test here signs a device in against it | `docs/deployment.md` §8 |
| Performance: start-up, channel switching, memory over 30 minutes | Only the device's numbers count (`CLAUDE.md`) | `docs/architecture.md` §7 checklist |

## 8. Checks on the TV after installing

The full plan for the TV, the iPhone and a real stream, in Turkish for the owner, is
`docs/gercek-cihaz-testi.md`. The list below is the app's basics.

- [ ] The TV home screen shows the ZUMROS TV banner; OK on it opens the app.
- [ ] The app shows a code; approve it in the panel (**Cihazlar → TV eşleştir**) for Zümra's
  account. The TV opens by itself, and the only source plays.
- [ ] Channel up/down, the channel panel (OK), its categories (Left), search, favorites,
  a channel's dialog (OK held).
- [ ] Focus is always visible: a rose-gold border on the row, key or button that has it.
- [ ] Settings: the picture's shape, the banner's time, the logo and clock, the buffer.
- [ ] Back from every screen; the app resumes the last channel after a restart.
- [ ] The clock shows Turkey's time.
- [ ] Disable the source in the panel, press **Tekrar kontrol et**: playback stops, nothing
  else plays.
- [ ] Revoke the TV in the panel: it shows a new code at its next request.
- [ ] Watch one channel for 30 minutes; note any rebuffering, freeze or dropped frame as the
  panels open.

On an Android phone: the app drawer shows the ZUMROS TV icon, and a tap opens the app.

### A signed channel (ATV)

Once the administrator's own playlist with the `zumros-token-url` entry is a source in the
panel (`docs/channel-management.md` §1). Write down what you see; none of it has been done.

- [ ] **It opens:** the channel plays. If it fails, note the error text; the panel's
  **Tanılama** page shows its code (`sign.…`), which says which service refused and how.
- [ ] **Time to the first picture:** from choosing the channel to the picture, three times;
  and once more within a minute (the remembered signature is reused, so it should be faster).
- [ ] **Picture and sound in step**, at the start and after 30 minutes.
- [ ] **Quality:** the picture is 1080p when the connection allows (debug build: the metrics
  overlay shows the resolution and bitrate).
- [ ] **Long playback:** 2 hours without a stop; then leave it on past the signature's
  lifetime (about 12 hours as captured) or resume the channel after that long, and note
  whether it goes on by itself, at most with a short buffering pause.
- [ ] **Channel change:** to another channel and back, ten times quickly with the remote;
  the right channel plays every time and nothing plays a channel you left.
- [ ] **The internet drops:** unplug the router for 30 s, then 3 minutes; the channel comes
  back by itself, or shows "Bu kanala ulaşılamıyor" with Retry, which then works.
- [ ] **After a restart of the app:** it resumes the signed channel at start.
- [ ] **The remote:** channel up/down onto and off the signed channel, the panel, Retry on
  the error panel.
