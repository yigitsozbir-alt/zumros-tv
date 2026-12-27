# ZUMROS TV

A private live-TV service for two people, Yiğit (the administrator) and Zümra: a native
Android app for the TV and the phone, a small backend, and web pages. Each account adds, on
the web, the playlists and Xtream Codes accounts it is authorized to use, and its own devices
get them. Nobody types a playlist address on a TV. Friends can watch together: Watch Party, on
the TV and on a phone's web page.

The primary device is the Xiaomi Mi Stick (MITV-AXTU0, Android TV OS 14). The app runs on
Android TV and Android phones from Android 9 (API 28).

> **Legal use only.** ZUMROS TV ships no channels, playlists or stream addresses. Add only
> sources you are authorized to use.

## The parts

| Part | What it is | Code |
|---|---|---|
| Android app | Sign-in, the account's own sources, full-screen Media3 playback, the floating channel panel, favorites and personal numbering synced between devices. TV layout for the remote, touch layout for phones | `app/` |
| Backend | A Cloudflare Worker with a D1 database: accounts and roles, devices and revocation, encrypted sources, sync, rate limits, an audit trail. REST API `docs/api.md` | `server/` |
| Web pages | Served by the same Worker, for a phone and a desktop: own sources and Watch Party for every account; users with their sources, devices, diagnostics and the audit history for the administrator | `admin/` |

There is no public registration, no analytics and no third-party SDK. The app talks only
to your own server and to the playlist and stream addresses of your sources.

## Status (2026-12-27)

| | State |
|---|---|
| Backend, admin panel, Android app | Implemented; the automated tests run in CI (`docs/testing.md`) |
| The interface | Rebuilt on 2026-12-11 from the owner's design reference (`docs/design.md`) |
| Own sources, friends and Watch Party, the administrator's audited access | On the branch `claude/watch-party-179830563225131` only: neither deployed nor released |
| The integration scenario (own sources, sync, revocation, pairing, a room; `docs/testing.md` §3) | Passes against the real Worker run locally in CI |
| Deployment to Cloudflare | Done by the owner on 2026-12-10 (`docs/deployment.md`); later server changes go live only with the owner's approval |
| Testing on the Mi Stick, on a real phone, with a real stream | **Not done yet**: needs the owner's devices and sources |
| Performance figures | None yet; they count only when measured on the device (`docs/architecture.md` §8) |

## Getting started (owner)

1. **Deploy the backend and the panel** on your Cloudflare account and create the two
   accounts: [`docs/deployment.md`](docs/deployment.md).
2. **Add sources** on the web, each account its own (Kaynaklarım → Kaynak ekle).
3. **Set the server address** for the app builds: the repository variable
   `ZUMROS_API_BASE_URL` (`docs/deployment.md` §7).
4. **Set up the release environment** that alone holds your signing key, kept out of git:
   [`docs/release.md`](docs/release.md) §2–3.
5. **Publish a release** with the Publish ZUMROS TV release workflow
   ([`docs/release.md`](docs/release.md) §8), then **install its APK on the TV**
   ([`docs/release.md`](docs/release.md) §4). For testing, the latest **Android** run in the
   Actions tab has the debug APK (artifact `zumros-tv-debug-apk`).

## Using the app

On the TV, with the remote:

| Key | While a channel plays |
|---|---|
| Up / CH+, Down / CH− | Next / previous channel |
| OK / Menu | The channel panel, focused on the playing channel |
| Left / Right / Info | The channel's banner, the logo and the clock |
| Back | Close what is open; otherwise leave the app |

In the channel panel, OK plays a channel, holding OK opens its actions (favorite, hide, move,
number, backup streams, information) and Left opens the categories, Favoriler among them.
The two icons at its top are **Ara** (search, typed on the panel's own keys) and **Ayarlar**
(settings). Settings → Uygulama → **Kaynaklar ve hesap** shows the account, the sources,
**Başka bir cihazda giriş yap** (a one-time code for another device) and **Çıkış yap**.
Every screen and key is in [`docs/design.md`](docs/design.md).

On a phone the app has its own icon in the app drawer. The video sits on top: tap it for the
channel list, swipe up or down on it to change channel, and touch and hold a channel for its
actions.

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
| [`docs/design.md`](docs/design.md) | The interface: its system, every screen, the remote's keys |
| [`docs/brand.md`](docs/brand.md) | The logo, the launch intro, sign-in and pairing |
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
tokens or credentials. LeakCanary has no launcher entry here, so the only icon and TV tile
are the app's own; its screen opens with
`adb shell am start -n tv.zumros.app/leakcanary.internal.activity.LeakActivity`.

Backend and panel (Node.js 22):

```bash
cd server && npm ci && npm test       # Worker tests in workerd with a local D1
cd admin && npm ci && npm test        # panel tests; npm run e2e for the browser tests
```

`.claude/skills/` holds vendored Android agent skills (MIT); see
`.claude/skills/ANDROID_SKILLS_ATTRIBUTION.md`.
