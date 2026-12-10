# ZUMROS TV

A private live-TV service for two people: a native Android app for the TV and the phone, a
small backend, and a web admin panel. The administrator (Yiğit) adds the playlists and
Xtream Codes accounts he is authorized to use; both users (Yiğit and Zümra) sign in on
their devices and the channels are simply there. Nobody types a playlist address on a TV.

The primary device is the Xiaomi Mi Stick (MITV-AXTU0, Android TV OS 14). The app runs on
Android TV and Android phones from Android 9 (API 28).

> **Legal use only.** ZUMROS TV ships no channels, playlists or stream addresses. Add only
> sources you are authorized to use.

## The parts

| Part | What it is | Code |
|---|---|---|
| Android app | Sign-in, the shared sources, full-screen Media3 playback, the channel sidebar, favorites and personal numbering synced between devices. TV layout for the remote, touch layout for phones | `app/` |
| Backend | A Cloudflare Worker with a D1 database: accounts and roles, devices and revocation, encrypted sources, sync, rate limits, an audit trail. REST API `docs/api.md` | `server/` |
| Admin panel | A web app served by the same Worker: sources and who sees them, users, devices, diagnostics, audit history. Works on a phone and a desktop | `admin/` |

There is no public registration, no analytics and no third-party SDK. The app talks only
to your own server and to the playlist and stream addresses of your sources.

## Status (2026-12-09)

| | State |
|---|---|
| Backend, admin panel, Android app | Implemented; all automated tests pass in CI (`docs/testing.md`) |
| The 11-step scenario (admin adds a source → both users' phone and TV get it → disable → revoke) | Passes against the real Worker run locally in CI |
| Deployment to Cloudflare | **Not done**: the owner's step (`docs/deployment.md`) |
| Testing on the Mi Stick, on a real phone, with a real stream | **Not done yet**: needs the owner's devices and sources |
| Performance figures | None yet; they count only when measured on the device (`docs/architecture.md` §8) |

## Getting started (owner)

1. **Deploy the backend and the panel** on your Cloudflare account and create the two
   accounts: [`docs/deployment.md`](docs/deployment.md).
2. **Add sources** in the panel (Sources → Add source). They are shared with both accounts.
3. **Set the server address** for the app builds: the repository variable
   `ZUMROS_API_BASE_URL` (`docs/deployment.md` §7).
4. **Sign the release** with your own key, kept out of git:
   [`docs/release.md`](docs/release.md) §2–3.
5. **Download the APK** from the latest **Android** run in the Actions tab (artifact
   `zumros-tv-release`, or `zumros-tv-debug-apk` for testing) and **install it on the TV**:
   [`docs/release.md`](docs/release.md) §4.

## Using the app

On the TV, with the remote:

| Key | On full-screen video |
|---|---|
| Up / CH+, Down / CH− | Next / previous channel |
| OK / Menu | The channel sidebar, focused on the playing channel |
| Left / Right / Info | The channel banner |
| Back | Close what is open; otherwise leave the app |

In the sidebar: categories (including Favorites) at the top, search, and Menu on a channel
for its options (favorite, hide, number, move, backup streams). **Sources** in the category
panel shows the account, the sources, **Sign in another device** (a one-time code for a TV)
and **Sign out**.

On a phone: the video sits on top. Tap it for the channel list, swipe up or down on it to
change channel, and touch and hold a channel for its options. The app has no icon in the
phone's app drawer (owner decision): open it from **Settings → Apps → ZUMROS TV → Open**.

When a channel fails, the app retries it and then tries that channel's own other addresses.
It never switches to another channel by itself.

## Documents

| Document | For |
|---|---|
| [`CLAUDE.md`](CLAUDE.md) | Requirements, decisions, rules and the dependency allowlist |
| [`docs/architecture.md`](docs/architecture.md) | How the app and the ecosystem fit together; player design; milestones; device checklist |
| [`docs/backend.md`](docs/backend.md) | Why Cloudflare instead of Firebase; the Worker, database and sync |
| [`docs/api.md`](docs/api.md) | The REST API |
| [`docs/security.md`](docs/security.md) | Threats, protections, known gaps |
| [`docs/deployment.md`](docs/deployment.md) | Deploying, creating the accounts, adding sources |
| [`docs/operations.md`](docs/operations.md) | Users, devices, revocation, secrets, backups, troubleshooting |
| [`docs/release.md`](docs/release.md) | Signing, artifacts, installing on the TV and phones |
| [`docs/testing.md`](docs/testing.md) | Test levels, the integration scenario, what is not tested |
| [`docs/channel-management.md`](docs/channel-management.md) | The personal lineup and stream recovery |
| [`docs/ui-showcase.md`](docs/ui-showcase.md) | Screenshots from the TV emulator |

## Building locally

Android (JDK 21, Android SDK with platform 37.2):

```bash
./gradlew testDebugUnitTest          # JVM unit tests
./gradlew lintDebug                  # Android lint
./gradlew assembleDebug              # app/build/outputs/apk/debug/app-debug.apk
./gradlew connectedDebugAndroidTest  # needs an API 34 Android TV emulator at 1080p
```

Pass `-Pzumros.apiBaseUrl=https://…` to build in a server address. Debug builds add a
metrics overlay, synthetic test channels (`tools/generate-test-streams.sh`) and LeakCanary;
their logs: `adb logcat -s ZumrosMetrics ZumrosDevice`. Log lines never contain addresses,
tokens or credentials.

Backend and panel (Node.js 22):

```bash
cd server && npm ci && npm test       # Worker tests in workerd with a local D1
cd admin && npm ci && npm test        # panel tests; npm run e2e for the browser tests
```

`.claude/skills/` holds vendored Android agent skills (MIT); see
`.claude/skills/ANDROID_SKILLS_ATTRIBUTION.md`.
