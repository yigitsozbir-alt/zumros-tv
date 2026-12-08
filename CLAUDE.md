# ZUMROS TV

ZUMROS TV is a premium, native **Android TV** app for watching **live television
from M3U/M3U8 playlists that the user imports**. Its primary target is the
**Xiaomi Mi Stick, model MITV-AXTU0, running Android TV OS 14 (API level 34)**.
Its goal is smooth, reliable HD live playback, particularly on low-memory TV devices.

**Performance is the highest priority.** When a choice trades performance
against convenience, features or code elegance, performance wins.

## Status

- Requirements confirmed on 2026-12-08 (below).
- Architecture, dependency evaluation and milestone plan: `docs/architecture.md`.
- **Milestone 1 code is implemented** (2026-12-08): playlist import, Media3
  playback, channel up/down, channel list overlay, loading/buffering/error
  states, debug metrics, debug-only test channels. CI builds the debug APK and
  runs unit, lint and emulator tests.
- **Not yet done for M1:** any testing on the MITV-AXTU0, playback of a real
  authorized stream, the device facts below, and the performance baseline.
  Nothing may be described as tested on the device until it has been.

## Product requirements (confirmed)

Features:

- Import M3U/M3U8 playlists.
- Channel categories and logos.
- Search and favorites.
- Full-screen live video playback.
- Channel up/down with the TV remote.
- EPG, when the playlist supplies one.
- Persistent user settings.
- Clear loading, buffering and playback-error states.

Constraints:

- Legal, authorized, free live streams only.
- No accounts, no subscriptions, no backend, no analytics.
- Keep dependencies minimal: only what **Dependencies** below allows.

Not in scope, because they aren't in the confirmed feature list. Add one only
if the user asks: DRM-protected streams, recording, timeshift or catch-up,
background audio, picture-in-picture, provider logins (Xtream Codes, portal/MAC),
parental controls, remote crash reporting.

Legal-content rules:

- The app ships **no** playlists, channel lists or stream URLs, neither bundled
  nor downloaded from us. Users import their own.
- Never commit a real playlist or a real channel or stream URL: not in code,
  tests, fixtures or docs. Fixtures use reserved domains (`example.com`, `.invalid`).
- The import screen states that the app is for streams the user is authorized to watch.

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
| Form factor | TV-only: `android.software.leanback` required, touchscreen not required |
| Language and build | Kotlin, Gradle Kotlin DSL, version catalog `gradle/libs.versions.toml`; latest stable SDK, AGP and Kotlin at bootstrap |
| Content | User-imported M3U/M3U8 playlists of legal free live streams; nothing bundled |
| Stream types | HLS (M3U8), plus HTTP progressive and MPEG-TS, which Media3 plays without extra modules |
| EPG source | The XMLTV file the playlist header points to (`url-tvg` / `x-tvg-url`), plain or gzip. No separate EPG URL entry |
| Accounts, subscriptions, backend | None. The app fetches only the playlist, EPG, stream and logo URLs from the user's playlist |
| Analytics | None. Performance metrics are local and debug-build only, never transmitted |
| DRM | Not supported. A protected stream shows an "unsupported stream" error |
| Settings storage | Preferences DataStore |
| Dependency injection | Manual: one `AppContainer` built in `Application`. No DI framework |
| Modules | Single `:app` module; a `:baselineprofile` test module is added in Milestone 5 |
| Navigation | A small typed back stack in app code. No navigation library |
| UI toolkit | Compose + `androidx.tv:tv-material`. No Leanback, no XML layouts |
| Visual style | Original, minimalist and dark: charcoal/navy with restrained turquoise accents |

### Unresolved: need the user's decision

Decisions 1–3 (application ID, `minSdk`, cleartext) were resolved on 2026-12-08 and moved to the table above.

| # | Decision | Options | Recommendation | Needed by |
|---|---|---|---|---|
| 4 | Playlist import sources | URL entry; local file through the document picker (only if the device has one); USB | URL entry in v1. Add file import only if the device check passes | URL in M1; the rest by M3 |
| 5 | Number of playlists | One active playlist, or several | One in v1 | M2 |
| 6 | EPG scope | Now/next and the rest of today, shown in the banner and channel list; or a multi-day grid guide | Now/next + today. It fits in memory without Room; a grid guide would justify Room | M4 |
| 7 | Stream types beyond HLS and HTTP progressive/TS | DASH without DRM (+1 Media3 module), RTSP (+1 module), RTMP, UDP multicast | None until a playlist you use needs one | When needed |
| 8 | UI languages | English only, or English plus others | Your choice. All text is in `strings.xml` either way | Release |

### Settled by measurement on the device

These are settled by measurement, not opinion:

- buffer durations and byte cap
- tunneled playback on or off
- logo memory and disk cache sizes
- channel-zap settle delay and buffering-indicator delay
- whether EPG data needs Room because it doesn't fit its memory budget

Record each value and the measurement behind it in `docs/architecture.md`.

## Architecture

This is a summary. Details, data flows and the player design are in `docs/architecture.md`.

- **Video-first single Activity.** One full-screen `SurfaceView` sits at the
  bottom; Compose overlays draw above it: info banner, channel list, search,
  settings, playlist import. Overlay changes never recreate the video surface.
- **One player.** `PlayerController` owns the only `ExoPlayer`. It is created in
  `onStart`, released in `onStop` and reused for every channel switch.
- **Data.**
  - `PlaylistRepository`: download, file cache, streaming M3U parse, in-memory `ChannelIndex`.
  - `EpgRepository`: streaming XMLTV parse, filtered to the playlist's channels and a time window.
  - `SettingsRepository`: Preferences DataStore.
- **UI state.** MVVM with one `UiState` `StateFlow` per screen and a
  `Channel(Channel.BUFFERED)` effects stream (`android-dev`). ViewModels are
  built with `viewModelFactory { initializer { … } }` from `AppContainer`.
- **Errors.** Repositories are the error boundary: they return `Result` with a
  sealed error type, and `IOException` never reaches the UI (`android-data-layer`).
  `PlayerController` maps `PlaybackException` to a UI-level playback error the same way.

### Rules

- Identify a channel by a stable key: its `tvg-id` when present and unique,
  otherwise its stream URL. Favorites, last channel and focus restoration use
  the key, never a list index.
- Inject `CoroutineDispatcher`s. Never hard-code `Dispatchers.IO` / `Dispatchers.Main`.
- **No background work**: no WorkManager, services, alarms or polling loops. The
  playlist and EPG refresh on app start when stale, or when the user asks.
- **Streaming, bounded parsing.** Read playlists line by line and XMLTV with
  `XmlPullParser`. Never load a whole file into a `String`. Enforce a maximum download size.
- **Startup never waits for the playlist.** The last channel's stream URL is
  stored with the settings, so playback can start before the playlist is parsed.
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
- Recover from `ERROR_CODE_BEHIND_LIVE_WINDOW` silently: return to the live edge and prepare again.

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

Debug builds show a metrics overlay and log to Logcat, using Media3's
`AnalyticsListener` / `PlaybackStatsListener`:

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

These colour tokens are an initial proposal. Tune them on the real TV, which
shifts colours and crushes near-black tones. Contrast is measured against
`background` unless noted.

| Token | Value | Use | Contrast |
|---|---|---|---|
| `background` | `#0E131A` | Charcoal-navy base | — |
| `surface` | `#161D27` | Overlays and panels | — |
| `surfaceRaised` | `#1E2733` | Unfocused cards and rows | — |
| `textPrimary` | `#E6EAF0` | Primary text | 15.4:1 |
| `textSecondary` | `#9AA5B4` | Secondary text | 7.5:1 (6.0:1 on `surfaceRaised`) |
| `accent` | `#2EC4B6` | Focus, the playing channel, the primary action | 8.6:1 |
| `onAccent` | `#0E131A` | Text on `accent` | 8.6:1 |
| `error` | `#FF6B6B` | Error text and icons | 6.7:1 |

- **Restrained accent.** Use turquoise for the focus indicator, the
  playing-channel marker and a focused primary button. No other large accent fills.
- **Focus is the primary input.**
  - Every focusable element shows a clear focused state: a turquoise border plus
    tv-material's scale.
  - The playing channel has its own marker. Never conflate focus with selection.
  - Each screen requests initial focus from a `LaunchedEffect` keyed to its
    loaded content.
  - Restore focus by channel key after Back or a refresh.
  - Overlays trap focus.
  - Rows let left/right escape at their ends.
  - Throttle the expensive response to a held key, not the key handler.
  - Details are in `compose/references/focus-navigation.md`.
- **Layout.** Use a 1920×1080 canvas. Keep essential content inside 48 dp
  horizontal and 27 dp vertical safe margins; video and backgrounds may bleed to the edges.
- **Typography.** Use the tv-material type scale and nothing smaller than its
  smallest body or label style. Check legibility on the TV at viewing distance (about 3 m).
- **Motion.** Use motion only where it serves a function: focus feedback and
  progress indicators. No decorative or looping animation, shimmer placeholders,
  parallax, crossfades between channels or auto-advancing carousels. Overlays
  appear and disappear without transitions unless a short fade measurably helps.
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
- **On the MITV-AXTU0**, every milestone:
  - Cold start, channel-switch latency, rebuffering and dropped frames, recorded
    in `docs/architecture.md`.
  - A 30-minute playback soak with stable memory (`dumpsys meminfo`) and a clean LeakCanary.
- **From Milestone 5**: Macrobenchmark for startup, channel switching and list
  scrolling, plus generated baseline profiles.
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
builds run in GitHub Actions (`.github/workflows/android.yml`). Locally, with
JDK 21 and an Android SDK (platform 37.2):

```bash
./gradlew testDebugUnitTest          # JVM unit tests
./gradlew lintDebug                  # Android lint (abortOnError)
./gradlew assembleDebug              # debug APK
./gradlew assembleRelease            # R8-minified, unsigned
./gradlew connectedDebugAndroidTest  # D-pad and playback tests; API 34 TV emulator, 1080p
tools/generate-test-streams.sh       # regenerate the debug-only test channels
```

CI uploads the debug APK as the `zumros-tv-debug-apk` artifact. On failure it
turns compile, lint and test errors into run annotations
(`.github/scripts/annotate-gradle-failure.sh`).

The pure-Kotlin `core/` package has no Android imports, so its tests also run on
a plain JVM. Keep it that way.
