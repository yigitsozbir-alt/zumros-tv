# Testing ZUMROS TV

What is tested, how to run it, and what is **not** tested. Numbers are from CI runs on
2026-12-09; the PR description gives the runs for the code under review.

## 1. Test levels

| Level | Where | Runs | Count |
|---|---|---|---|
| Android JVM unit tests | `app/src/test` | `./gradlew testDebugUnitTest` | 431 |
| Android lint | `app/` | `./gradlew lintDebug` (`abortOnError`) | — |
| Android instrumented tests: D-pad focus, playback of the test channels, Keystore storage, phone layout, launch entry | `app/src/androidTest` | `./gradlew connectedDebugAndroidTest` on an API 34 Android TV emulator at 1080p | 63 |
| Backend: every route against a local D1 inside `workerd` | `server/test` | `cd server && npm test` | 129 in 12 files |
| Admin panel: components and pages (Vitest, Testing Library, jsdom) | `admin/src/test` | `cd admin && npm test` | 88 in 9 files |
| Admin panel end to end: the built panel in Chromium at phone (375×812, touch) and desktop (1440×900) sizes, against a faked API | `admin/e2e` | `cd admin && npm run e2e` | 28 |
| The integration scenario, the app's client code against the real Worker | `app/src/test/.../LiveServerScenarioTest.kt` | CI job "Live scenario" (§3) | 1 scenario, 11 steps |
| Secret scan, dependency audit | `.github/scripts/scan-secrets.sh`, `npm audit` | every push | — |
| Release key script: refusals, key type, base64 copy, no password in the output | `tools/release/create-key-test.sh` | every push, in the secret-scan job | 15 checks |
| Deploy script: keys made once and never replaced or printed, 32-byte base64, order, stops on any failure | `server/scripts/deploy.test.mjs` (`npm run test:deploy`) | every push, in the backend job | 9 tests |
| UI showcase: screenshots of the real app driven by key events | `tools/showcase` | workflow "UI showcase" | 30 shots |

CI runs all of it on every push to a branch (`.github/workflows/android.yml`,
`backend-web.yml`, `ui-showcase.yml`). Android builds need the Android SDK and Google's
Maven repository; the cloud sessions that wrote this code have neither, so Android tests
run in CI only. The backend and panel tests also run in a plain container with Node 22.

All test data is synthetic: addresses on `example.com` and `.invalid`, test patterns made
by `tools/generate-test-streams.sh`, accounts and passwords made up per run. No real
playlist, stream or credential is used anywhere.

## 2. What each suite covers

**Android unit tests** (JUnit 4, `kotlinx-coroutines-test`, MockWebServer): M3U and XMLTV
parsing with malformed input; the channel index, search, favorites, numbering and zapping;
the lineup store and its merge; stream recovery (`RecoveryPolicy`, `PlayerController`);
the API client against a mock server (every error code, cleartext refusal, size limits);
sign-in, catalog, sync and revocation in `AccountRepository`; the encrypted account file;
the lineup and settings document merges; and `MainViewModel` with fakes for sign-in, the
empty state, source removal, sync, history and device codes.

**Instrumented tests** (Compose UI test v2 APIs, `performKeyInput`, semantics-first):
- `TvFocusTest`, `ChannelManagementFocusTest`: initial focus, channel up/down, focus
  restored by channel key, overlays trapping focus, the OK press that opens the sidebar.
- `AccountScreensFocusTest`: sign-in and Sources screens with the D-pad.
- `PhoneLayoutTest`: the touch layout (video on top at 16:9, taps, swipes, long-press,
  move buttons, landscape sidebar). The TV emulator has no phone-sized window, so the test
  draws a 411×891 dp box at density 1 inside it and touches that. **It is not a run on a
  phone or a phone emulator.**
- `LaunchEntryTest`: the app is a TV launcher entry and is reachable from Settings, and
  is never in a phone's app drawer.
- `TestChannelsPlaybackTest`: the bundled test channels really play through Media3.
- `KeystoreAccountStoreTest`: the account file round-trips through the Android Keystore
  and is unreadable without its key.

**Backend** (Vitest with `@cloudflare/vitest-plugin`, migrations applied fresh per file):
authentication (setup, prelogin without username probing, both clients, codes, invites,
resets, logout, expiry), authorization of every `/admin/*` route for a `user`, source
permissions and the catalog, input validation, secret exposure (no admin response, audit
entry, event or error contains an address, password, token, code or key), revocation,
every rate limit, the source test's address checks, and the scenario of §3 inside
`workerd` (`server/test/integration.test.ts`).

**Admin panel:** every page against a faked API: sign-in, setup, invites, sources (add,
edit, access, test, reload, delete), users, devices, diagnostics, audit; layouts that fit
a phone screen; and that the built page has no inline script or style (the CSP forbids
them).

## 3. The integration scenario

Two tests walk the eleven steps of the scenario, at two levels:

| Step | `server/test/integration.test.ts` (HTTP inside `workerd`) | `LiveServerScenarioTest` (the app's own client code over HTTP) |
|---|---|---|
| 1. Yiğit logs in | ✓ | ✓ setup with the bootstrap token, then `AccountRepository.signIn` |
| 2. Yiğit adds a source | ✓ | ✓ through the admin API, as the panel does |
| 3. The source is available to both users | ✓ | ✓ both user ids in its access list |
| 4. Zümra logs in | ✓ | ✓ on a phone, after accepting her invite |
| 5. Zümra sees the authorized source | ✓ | ✓ in her synced catalog |
| 6. Zümra cannot modify or delete it | ✓ | ✓ `403` for update, delete, access change and the user list |
| 7. A phone synchronizes the catalog | ✓ | ✓ `refreshCatalog` |
| 8. An Android TV synchronizes the catalog | ✓ | ✓ the TV signs in with a code from the phone; a favorite and the active source set on the phone reach it |
| 9. A source is disabled | ✓ | ✓ |
| 10. Both devices receive the updated state | ✓ | ✓ the source leaves both catalogs |
| 11. A revoked device loses access | ✓ | ✓ the TV gets `401`, deletes its token and its encrypted account file, and stays signed out when the source is enabled again; the phone gets it back |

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
on a 1080p TV emulator with remote-control key events (`tools/showcase/capture.sh`): sign-in,
a refused password, the empty state, the administrator sharing a source, playback, the
sidebar, errors, search, the Sources screen and a restart. Screenshots and a contact sheet
are the `zumros-tv-ui-showcase` artifact; each shot is marked "ok" only when the script
confirmed the state on screen. `docs/ui-showcase.md` describes an earlier run.

## 5. Security checks

- `scan-secrets.sh` on every push (`docs/security.md` §8).
- `npm audit --audit-level=high` for the Worker and (production dependencies) the panel.
- The backend's secret-exposure and authorization tests (§2).
- Android lint, including its security checks, with `abortOnError`.

## 6. Not tested yet

These need the owner's hardware or accounts; nothing may be described as tested on them
until it has been.

| Not tested | Why | How the owner checks |
|---|---|---|
| Anything on the Xiaomi Mi Stick (MITV-AXTU0) | Cloud sessions cannot reach the device | Install the APK (`docs/release.md` §4); go through §7 |
| Any real phone, or a phone emulator | CI has a TV emulator only | Install the same APK on an Android phone; open it from Settings → Apps |
| A real, authorized stream | No real stream may be used in tests | Add your own source in the panel and watch it |
| A deployed Worker on Cloudflare | Deployment is the owner's step | `docs/deployment.md` §8 |
| Performance: start-up, channel switching, memory over 30 minutes | Only the device's numbers count (`CLAUDE.md`) | `docs/architecture.md` §7 checklist |

## 7. Checks on the TV after installing

- [ ] Sign in as Zümra with the remote; the only source opens and plays.
- [ ] Channel up/down, the sidebar (OK), categories, search, favorites.
- [ ] Back from every screen; the app resumes the last channel after a restart.
- [ ] Sign another device in with **Sources → Sign in another device**.
- [ ] Disable the source in the panel, press **Check again**: playback stops, nothing else
  plays.
- [ ] Revoke the TV in the panel: it returns to the sign-in screen at its next request.
- [ ] Watch one channel for 30 minutes; note any rebuffering or freeze.
