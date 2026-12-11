# ZUMROS TV: architecture and plan

Status: proposed on 2026-12-08; **Milestone 1 implemented** the same day
(validation on the device pending, see §6). The private ecosystem (accounts, backend, admin
panel, phones) was added on 2026-12-09 (§0). The binding rules are in `/CLAUDE.md`; this
file explains them and holds the plan, the dependency evaluation, the device
checklist and the performance records.

## 0. The ecosystem (2026-12-09)

```
 Admin panel (browser) ──cookie session──┐
                                          ▼
 Android TV / phone ──bearer token──► Cloudflare Worker  /api/v1 + panel files
   AccountRepository                      │  auth, roles, devices, rate limits, audit
   ├─ ApiClient (OkHttp)                  │  sources encrypted with SOURCE_KEY
   ├─ AccountStore: account.bin           ▼
   │   (Keystore AES-GCM)             D1 (SQLite): users, devices, codes, sources,
   └─ SyncStateStore                      access, documents, history, events, audit
        │
        └──► playlist / Xtream / stream addresses of the sources (never via the Worker)
```

- **Who does what.** Yiğit (role `admin`) manages sources, access, users and devices in the
  panel. Zümra (role `user`) only watches. The Worker decides every permission from the
  database; the apps never decide a role (`docs/security.md` §2).
- **Sign-in.** The app derives a key from the password (PBKDF2) and gets a device token,
  kept only in `account.bin`. A TV can instead sign in with a one-time code from a phone or
  the panel. The catalog comes back with the session.
- **The catalog** lists the enabled sources the user may play, with their addresses. The
  device checks it at start-up, on resume and on Check again (`If-None-Match`, so usually a
  `304`). One source opens by itself; with several, the last one watched on any device
  opens, or the user chooses; with none, the Sources screen shows an empty state. A
  source that leaves the catalog stops at once and nothing else plays in its place.
- **Playback stays on the device.** The Worker never fetches or parses a playlist or a
  stream: the app downloads and plays them exactly as in §1–§4, from the source's address.
- **Sync.** Favorites, hidden channels, numbering, backups (per source) and the active
  source and last channel (settings) are documents merged per entry on the devices
  (`docs/backend.md` §5). Channel keys travel only as hashes.
- **Revocation.** Any `401` signs the device out: the account file, cached playlists,
  lineup files and sync state are deleted and the sign-in screen opens.
- **Layouts.** A TV (UI mode television) always gets the D-pad layout below. A device with a
  touchscreen and no TV UI mode gets the touch layout (`ui/ScreenLayout.kt`): on a narrow
  screen the video sits on top at 16:9 with the banner or the channel list below it; a wider
  screen is laid out like the TV, with the floating channel panel. The player, recovery and
  channel rules are the same on both.

Details: `docs/api.md` (contract), `docs/backend.md` (server), `docs/security.md`,
`docs/deployment.md`, `docs/operations.md`, `docs/testing.md`, `docs/release.md`.

## 1. Shape of the app

```
MainActivity (single Activity, Compose)
├── Video layer:   AndroidView(SurfaceView) ◄── PlayerController
└── Overlay layer: Compose + tv-material
    ├── InfoBanner and PlayerTopBar (logo, clock), buffering and error states
    ├── ChannelBrowser: the floating channel panel, left side, over live video
    │     (categories · favorites · personalized order · channels · search and settings icons)
    ├── SearchPanel, and ChannelDialog for one channel's actions
    ├── SettingsScreen (the viewer's choices, the app, the device, diagnostics)
    ├── SignInScreen or PairingScreen (not signed in, or signed out by the server)
    └── SourcesScreen (the account, its sources, device codes, sign-out; the empty state)

AppContainer (manual DI, created in Application.onCreate)
├── OkHttpClient: one instance for playlist, EPG, streams and logos
├── SettingsRepository  → Preferences DataStore
├── AccountRepository   → ApiClient (OkHttp) → the Worker; AccountStore (account.bin), SyncStateStore
├── PlaylistRepository  → OkHttp → playlist file in filesDir → M3uParser → ChannelIndex (memory)
├── LineupRepository    → one lineup file per source in filesDir/lineup/account
├── EpgRepository       → OkHttp → gzip → XmltvParser (XmlPullParser) → EpgIndex (memory)
├── PlayerController    → ExoPlayer: HLS, OkHttpDataSource, LoadControl, MediaCodecSelector
│                         + PlaybackMetrics (debug builds)
└── ImageLoader (Coil, from M2): sized requests, capped caches, shares OkHttpClient
```

The video layer is always present, and overlays never resize or recreate the
surface. This keeps a single decoder pipeline alive while the user browses.
Browsing over live video is the "TV" experience; a separate browse screen
would mean stopping and restarting playback.

**Channel panel (browsing confirmed 2026-12-09; this form by the owner on 2026-12-11).**
Channels are browsed in a panel that floats at the left of the screen, and the video keeps
playing around and behind it whenever playback is active. It replaces the K10 sidebar.
- **Navigation:** D-pad only. Every focusable item shows the same focused state (a rose-gold
  border, a lighter fill and a slight scale), and the playing channel has its own marker,
  never the focus border.
- **What it holds:** categories, favorites, search, settings and the user's personalized
  channel order are all reached from it.
- **Now:** `ChannelBrowser` is this panel. Its category selector opens the categories in the
  same panel: All channels, Favorites, the playlist's groups and, when some are hidden,
  Hidden. Search and Settings are the two icons beside it. Channels are in the personal
  lineup's order (`docs/channel-management.md`).
- **Layout:**
  - The panel leaves the video the main thing on screen: 322 dp of the 960 dp canvas, inset
    from the screen's edges, with the picture visible all around it.
  - It shows five whole channel rows and keeps the focused row in a fixed place, so a held
    key moves the list and not the focus mark (`RowSlots`).
  - A channel's actions are a dialog over the dimmed picture (`ChannelDialog`), opened by
    holding OK or with Menu. Search is a floating panel with its own Turkish keys
    (`SearchPanel`). Both open only when asked for.
  - The measures are in `ZumrosDimens`, to be tuned on the TV. Every screen, measure and key
    is in `docs/design.md`.

### Package layout (single `:app` module, as of 2026-12-11)

```
app/src/main/java/tv/zumros/app/
  ZumrosApplication.kt, AppContainer.kt, MainActivity.kt
  core/                 pure Kotlin, no Android imports; unit-tested on the JVM
    playlist/           Channel, Playlist, M3uParser, StreamUrls, SourceNames, PlaylistRepository
    playback/           PlayerController, PlaybackEngine (interface), PlaybackErrors,
                        PlaybackTuning, PlaybackMetrics, StreamType, CodecOrdering, EventWindow
    channels/           ChannelZapper, ChannelSearch, Lineup, LineupStore, StreamBackup
    xtream/             XtreamAccount, XtreamClient
    account/            AccountRepository, AccountStore
    remote/             ApiClient, ApiModels, NetworkMonitor (interface), Pbkdf2
    sync/               SettingsDoc, LineupDoc, LineupRebase, SyncStateStore
    json/, net/, storage/   Json and JsonReader, HttpClients, SealedFile
  data/settings/        Settings + SettingsStore (interface), SettingsRepository (DataStore)
  data/credentials/     KeystoreKeys (the Android Keystore key behind account.bin)
  data/network/         AndroidNetworkMonitor
  playback/             ExoPlaybackEngine (Media3), HardwareFirstCodecSelector
  diagnostics/          DeviceReport, DeviceFactsReader (the device's facts, for Settings and the log)
  ui/                   MainViewModel, TvUiState, TvScreen (root, remote keys), ScreenLayout, Messages
    theme/              Tokens (colours, measures, motion) and Theme (ZumrosTheme, ZumrosType)
    components/         FocusCard, ActionRow, RowSlots, KeyPad, Entrance, ClockText, ZumrosIcon,
                        ZumrosButton, ZumrosTextField, ZumrosCheckbox, ZumrosTab, LoadingIndicator, …
    player/             VideoSurface, VideoFrame, InfoBanner, PlayerTopBar, PlaybackStatusLayer
    channels/           ChannelBrowser (the panel and its categories), ChannelDialog, SearchPanel
    settings/           SettingsScreen, SettingsFormat
    account/            SignInScreen, PairingScreen, ConnectionScreen, SourcesScreen
    brand/              BrandMark, BrandPage, BrandSplash
    debug/              MetricsOverlay (debug builds only)
  data/epg/             (M4)

app/src/debug/assets/testmode/   synthetic test channels (debug builds only)
```

`ChannelIndex` from the original plan is `Playlist` (channels plus a key-to-index
map). The "back stack" is an `Overlay` value in `TvUiState` (the channel panel, Settings,
Sources, sign-in) with the panel's own states beside it (categories, search, a channel's
dialog); `MainViewModel.onBack` closes them from the innermost out, and Sources opened from
Settings goes back to Settings.

### Navigation

`Destination` is a sealed type, and `BackStack` is a `SnapshotStateList<Destination>`
held by `MainActivity`'s ViewModel. A `BackHandler` pops the stack, and
`rememberSaveableStateHolder` keeps each destination's saveable state. That is
around 50 lines and needs no navigation library. Add one only if deep links or
many more destinations appear.

## 2. Data model and storage

**Channel**, parsed from `#EXTINF` and related lines:

| Field | Source |
|---|---|
| `key` | `tvg-id` when present and unique, otherwise the stream URL |
| `number` | 1-based position in the playlist |
| `name` | Text after the comma in `#EXTINF` |
| `group` | `group-title`, or `#EXTGRP` |
| `logoUrl` | `tvg-logo` |
| `streamUrl` | The URL line |
| `tvgId` | `tvg-id`, used to join EPG data |
| `userAgent`, `referrer` | `#EXTVLCOPT:http-user-agent`, `#EXTVLCOPT:http-referrer` (kept by the parser; applied per stream when a real playlist needs it) |

The playlist header (`#EXTM3U url-tvg="…"` or `x-tvg-url="…"`) supplies the EPG URL.
`#KODIPROP` DRM lines mark a stream as unsupported.

**ChannelIndex** is built once per parse on a background dispatcher. It holds
the channel list, the groups in playlist order, a key-to-position map, and
lowercase, accent-folded names for search. Lists exposed to UI are immutable.

**Storage**

| Data | Where | Why |
|---|---|---|
| Playlist content | Raw file in `filesDir`, parsed on start | Survives restarts without a network. DataStore would rewrite large payloads whole |
| Settings, playlist metadata, source kind, last channel, last bandwidth estimate | Preferences DataStore | Small key-value data |
| Channel lineup: custom numbers, favorites, hidden channels, linked backup streams | One text file per source in `filesDir/lineup/`, keyed by channel key | Survives refreshes; written 1 s after the last edit and on stop. See `docs/channel-management.md` |
| Xtream Codes sign-in | `noBackupFilesDir/xtream-account.bin`, AES-256-GCM, key in the Android Keystore | Never in DataStore or caches; the cached playlist holds credential-free placeholders |
| EPG | In memory, filtered to the playlist's channels and a time window | Room only if decision 6 picks a grid guide, or if measured data exceeds the memory budget |

**Initial settings** (a proposal):

| Setting | Default | Notes |
|---|---|---|
| Playlist URL | — | Stored with its last refresh time |
| Start on the last channel | On | Required behaviour, confirmed 2026-12-09; not a setting unless the user asks for a switch |
| Video scaling | Fit | Fit or zoom |
| Playlist refresh interval | 24 h | Checked on app start only |

## 3. Key flows

**Cold start** (startup requirements confirmed 2026-12-09)

1. `Application` builds `AppContainer`. This is cheap: no I/O on the main thread.
2. `MainActivity` shows the brand intro (`docs/brand.md` §2) over the screen below, about a
   second, while the `MainViewModel` reads the settings; it leaves once that screen is known.
   - **Signed in without Remember me:** the device is signed out with the server in the
     background, and the sign-in screen opens.
   - **Not signed in** (and no debug test mode): the sign-in screen opens.
   - **A last successfully watched channel is saved:** `PlayerController`
     prepares its stream URL at once, before the playlist is parsed, with the
     banner showing the saved number and name.
   - **A playlist but no saved channel:** the first channel plays once the
     playlist is parsed.
   - **Signed in, no source chosen yet:** the account's catalog decides (§0); with no
     source, the Sources screen's empty state.
   - The catalog and synced settings are checked in parallel; startup never waits for
     them.
3. In parallel, the cached playlist is parsed into `ChannelIndex` on a background
   dispatcher, and the overlays become usable when it is ready.
4. **Reconcile the saved channel with the playlist.** This runs after the cached
   playlist is parsed, and again after every refresh.

   | The saved key in the playlist | Action |
   |---|---|
   | Found, same stream URL | Keep playing; banner and list use the fresh name, number and group |
   | Found, different stream URL | Retune to the new URL: the channel has moved |
   | Not found | Stop the stale stream and open the channel panel with a short notice that the last channel is no longer in the playlist. Focus is on the first channel; choosing one plays it. Back from the panel, with nothing playing, leaves the app, as on the sign-in screen |

5. If the playlist is older than the refresh interval, it is refreshed in the
   foreground scope after playback has started. A failed refresh keeps the
   cached copy and shows a notice.
6. **Saving the last channel.**
   - **When:** a channel is saved once its first video frame has rendered
     (audio-only streams: once playback starts). A channel the user tuned to
     but that never played is not saved, so the next launch resumes the last
     one that worked.
   - **How:** the write goes to DataStore off the main thread. It doesn't wait
     for `onStop`, so a killed process still keeps it.
7. If the resumed channel fails, the normal error panel (Tekrar dene, Kanal listesi)
   appears; Up and Down still change channel, and Menu opens the channel panel.
8. `reportFullyDrawn()` fires on the first video frame, or when the sign-in or
   Sources screen is ready.

**Channel switch**

1. A CH± or D-pad Up/Down key updates the target channel and the banner immediately.
2. After the settle delay with no further presses, `setMediaItem` + `prepare` run
   on the same player. Superseded loads are cancelled, because the player only
   loads the current item.
3. Latency is measured from the last key press to `onRenderedFirstFrame`.

**Opening a source** (the import screen was removed on 2026-12-09)

1. The source comes from the catalog: an M3U address, or an Xtream account whose channel
   list the app requests itself.
2. OkHttp downloads the playlist, streaming to a temp file with a size cap.
3. The parse is validated: at least one channel, or a clear error.
4. The new file atomically replaces the cached copy. A source's `version` in the catalog
   changing makes the device download it again.

### Playback states and errors

| State | Shown as |
|---|---|
| Preparing (no first frame yet) | Channel banner + progress indicator |
| Rebuffering after playback started | Progress indicator, shown only after a short delay so brief stalls don't flicker |
| Recovering (retrying the channel or trying its own backup streams) | "Bu kanala yeniden bağlanılıyor" or "Bu kanalın yedek yayını deneniyor: n / m", shown at once |
| Error | A panel over the dimmed picture: the channel, the message, how many of the channel's streams were tried, **Tekrar dene** and **Kanal listesi** (`docs/design.md` §3.7) |

Recovery never leaves the channel: it retries, then tries the channel's own other
addresses (`RecoveryPolicy`; details in `docs/channel-management.md` section 4). A live
stream that ends is reconnected (at most 6 times in 10 minutes), repeated short stalls
switch to the channel's next address or warn, and a frozen picture with the sound going on
is reloaded.

| `PlaybackException` code family | User-facing category | Handling |
|---|---|---|
| `ERROR_CODE_BEHIND_LIVE_WINDOW` | None, then Unstable connection | Seek to the live edge and prepare again, silently, at most 3 times in 60 s; then the channel's next address, then the error |
| `IO_NETWORK_CONNECTION_FAILED`, `IO_NETWORK_CONNECTION_TIMEOUT` | No connection | One retry, then the channel's next address; the last address retries with backoff; then show the error |
| `IO_BAD_HTTP_STATUS`, `IO_FILE_NOT_FOUND` | Channel unavailable | One retry, then the channel's next address, then show the error |
| `PARSING_*`, `DECODER_INIT_FAILED`, `DECODING_FORMAT_UNSUPPORTED` | Unsupported stream | The channel's next address, then show the error |
| `DRM_*` | Protected stream not supported | The channel's next address, then show the error |

### Remote key map

This needs validating on the device: the stick's remote may not have CH±, Menu or Info keys.
The keys inside each panel are in `docs/design.md` §4.

| Context | Key | Action |
|---|---|---|
| Full-screen video, no overlay | D-pad Up, `KEYCODE_CHANNEL_UP` | Next channel in the active list (wraps) |
| | D-pad Down, `KEYCODE_CHANNEL_DOWN` | Previous channel in the active list (wraps) |
| | Center / Enter, `KEYCODE_MENU` | Open the channel panel, focused on the playing channel |
| | Left, Right, `KEYCODE_INFO` | Show the banner, the logo and the clock |
| | Back | Exit the app |
| The channel panel | Center / Enter | Play the focused channel and close the panel |
| | Center held, `KEYCODE_MENU` | The focused channel's actions |
| | Left | The categories |
| Any overlay open | Back | Close the innermost layer; focus returns to where it was |

The "active list" is the category the user tuned from: All, Favorites or a group.

## 4. Player design

- **Ownership.** `MainViewModel` owns `PlayerController`; a `DefaultLifecycleObserver`
  in `MainActivity` calls `start()` in `onStart` and `stop()` in `onStop`, which
  build and release the one `ExoPlayer`. The controller works through the
  `PlaybackEngine` interface (`ExoPlaybackEngine` in the app, a fake in tests), exposes
  a `StateFlow<PlaybackState>` and never hands the `Player` to composables; the
  video layer passes its `SurfaceView` in through `setVideoOutput`.
- **Surface.** `AndroidView(factory = { SurfaceView(it) })` calls `setVideoSurfaceView`
  on attach and `clearVideoSurfaceView` in `onRelease`. Aspect ratio comes from
  `onVideoSizeChanged` and is applied with `Modifier.aspectRatio`, so `media3-ui`
  isn't needed.
- **Renderers.** `DefaultRenderersFactory` with extensions off, decoder fallback
  on, and `HardwareFirstCodecSelector`. That selector takes
  `MediaCodecSelector.DEFAULT`'s list and stable-sorts `hardwareAccelerated`
  decoders first. Debug builds log the chosen decoder name.
- **Track selection.** No max video size or bitrate below the display and
  decoder capabilities. The initial bitrate estimate is seeded from the persisted
  last measurement.
- **Load control.** `PlaybackTuning` is computed from `ActivityManager.memoryClass`,
  `isLowRamDevice` and a `BufferProfile`, each time the player is created. It produces the
  buffer durations and `setTargetBufferBytes`. Values are recorded in §8 with their
  measurements.
- **Buffer profiles (K2).** A profile sets only how much is buffered before a channel starts
  and before it resumes after a stall. The minimum and maximum durations and the byte cap
  stay those of the device, so no profile uses more heap. All three are candidates to
  compare on the MITV-AXTU0, not measured values:

  | Profile | Start | After a stall | Trade-off |
  |---|---|---|---|
  | `LOW_LATENCY` | 1.5 s | 3 s | The M1 values: the quickest channel start, the least cushion |
  | `BALANCED` (default) | 3 s | 5 s | The audit's test candidate for live MPEG-TS |
  | `STABLE` | 4.5 s | 6 s | For a connection that keeps stalling: a slower start, more cushion |

  - A longer start buffer delays every channel switch by about the difference, on a
    stream that arrives at its own bitrate. Measure the switch latency in §8 per profile.
  - For HLS live streams Media3 starts at no more than half the target live offset,
    whatever the profile says, so the profile matters most for MPEG-TS.
  - The viewer chooses the profile in Settings → Oynatma → Arabellek (since 2026-12-11): it
    is kept with the viewer's settings on that device (`ViewerPrefs`), and choosing one
    stops and starts the player, so the playing channel reloads with it. `BALANCED` is the
    choice until the viewer makes one.
  - Debug builds can force a profile for a comparison run, whatever the setting says:
    `adb shell am start -n tv.zumros.app/.MainActivity --es buffer_profile stable`. The
    metrics overlay and Logcat (`ZumrosDevice`) show the active one.
- **HTTP clients (K4).** `HttpClients` builds two configurations of one OkHttp client, so
  they share its connection pool and dispatcher:
  - Playlists, EPG and the Xtream channel list: connect 10 s, read 30 s (a large Xtream
    account can take that long to start its list), and 5 minutes for the whole download.
  - Streams: connect 10 s, read 15 s, and no overall deadline, since a live stream never
    ends. A read that waits 15 s has stalled; the recovery in `docs/channel-management.md`
    §4 takes over.
- **Tunneling.** Off until measured: enable it only if the device's decoder
  advertises tunneled playback and measurements improve without A/V-sync issues.
- **Metrics.** `PlaybackStatsListener` + `AnalyticsListener`
  (`onRenderedFirstFrame`, `onDroppedVideoFrames`, `onVideoDecoderInitialized`,
  `onBandwidthEstimate`) feed a debug-only overlay and Logcat.

## 5. Dependency evaluation

Media3 is mandatory. Everything else had to earn its place against the confirmed requirements.

| Candidate | Verdict | Reason |
|---|---|---|
| Media3 `exoplayer` | **Use** | Mandatory. Includes progressive and MPEG-TS extractors |
| Media3 `exoplayer-hls` | **Use** | M3U8 streams are HLS |
| Media3 `datasource-okhttp` | **Use** | Streams share the app's OkHttp connection pool and redirect handling, with their own timeouts (`HttpClients`) |
| OkHttp | **Use** | Coil 3 needs a network artifact anyway; one HTTP stack for playlist, EPG, streams and logos. Brings MockWebServer for tests |
| Compose (ui, foundation) + `tv-material` | **Use** | TV components with focus visuals. Lazy lists come from Compose Foundation |
| `activity-compose`, lifecycle compose and ViewModel | **Use** | Compose host, lifecycle-aware collection, ViewModels |
| Preferences DataStore | **Use** | Settings and favorites are small key-value data |
| Coil 3 (`coil-compose` + `coil-network-okhttp`) | **Use from M2** | Logos need downsampling to the slot size, capped memory and disk caches, and cancellation in scrolling lists. Hand-rolled loaders are where leaks and OOMs come from |
| `profileinstaller` + Macrobenchmark | **Use from M5** | Baseline profiles cut startup and jank on weak CPUs; Macrobenchmark measures startup and channel switching |
| LeakCanary | **Debug only** | Leak detection without shipping anything |
| Hilt / Dagger / Koin | Reject | The object graph is about six singletons; a manual `AppContainer` is simpler and has no startup or annotation-processing cost |
| Retrofit | Reject | No REST API: downloads are plain GETs of files |
| kotlinx.serialization | Reject | No JSON anywhere: M3U and XMLTV use streaming parsers |
| Room | Reject for v1 | No relational or query needs. Reconsider only for EPG (decision 6) or if measured EPG data exceeds its memory budget |
| Paging 3 | Reject | The channel list is in memory, and lazy lists already virtualize it |
| Navigation Compose / Navigation 3 | Reject | A few overlays over one video surface; a typed back stack is enough |
| Phone Material 3, `material-icons-extended` | Reject | tv-material covers the components; the few icons are vector drawables |
| `media3-ui` / `media3-ui-compose` | Reject | A `SurfaceView` in `AndroidView` is enough, and no stock controls are wanted |
| `media3-session` | Reject for v1 | No background playback, and remote keys are handled in-app. Reconsider if voice or media-key control is requested |
| `media3-exoplayer-dash` / `-rtsp` | Pending | Decision 7 |
| FFmpeg or other decoder extensions | Reject | Contradicts hardware-first decoding and grows the APK |
| WorkManager | Reject | No background work |
| Leanback | Reject | Replaced by Compose for TV |
| Firebase, analytics, crash-reporting SDKs | Reject | "No analytics" |

## 6. Milestones

| # | Milestone | Scope |
|---|---|---|
| M0 | Setup | Skills, `CLAUDE.md`, this plan. **Done** |
| M1 | Playback core on the device | Described below |
| M2 | Browse | The channel panel (left side, over live video; confirmed 2026-12-09, a floating panel since 2026-12-11): All, Favorites and groups; the personalized order; Coil logos; favorites toggle; focus restoration by key; channel up/down within the active list. Done so far: the lineup (custom numbers, favorites, hidden channels), categories and search (`docs/channel-management.md`). Still to do: logos |
| M3 | Search and settings | Done on 2026-12-11: search on the panel's own Turkish keys, and a Settings screen with the settings that work (`docs/design.md` §3.6, §3.8). Sources are managed in the admin panel (decision 4) |
| M4 | EPG | XMLTV from `url-tvg`, gzip, streaming parse filtered to playlist channels; now/next in banner and list; scope per decision 6 |
| M5 | Hardening and release prep | Baseline profiles, Macrobenchmark suites, soak tests, tuning, app banner and icon, R8 rules, store-listing legal notice |

### Milestone 1: playback core on the device

**Goal:** prove smooth, hardware-decoded HD live playback and fast channel
switching on the MITV-AXTU0, and record the baseline that later milestones must not regress.

**Inputs needed:**

- Decisions 1–3.
- A playlist the user is authorized to use, with at least two live HLS streams,
  one of them 1080p. It is provided outside the repo and never committed.
- adb access to the stick over the network from the user's computer.
- An Android SDK where the build runs.

**Scope:**

1. **Bootstrap.**
   - Single `:app` module and version catalog, with M1 allowlist dependencies only.
   - Manifest per `CLAUDE.md`: leanback required, touchscreen not required,
     `LEANBACK_LAUNCHER`, placeholder banner. Since 2026-12-09 neither is required and
     `MainActivity` also has `INFO`, so `getLaunchIntentForPackage()` (Settings → App info →
     Open) starts it. Since 2026-12-11 it has `LAUNCHER` too, for a phone's app drawer (the
     owner's decision), and debug builds turn LeakCanary's "Leaks" launcher alias off, so
     the app's own entry is the only one (`LaunchEntryTest`, `tools/launcher/check.sh`).
   - Network security config per decision 3.
   - Theme tokens and typography.
   - StrictMode and LeakCanary in debug builds.
2. **`M3uParser`, test-first.** A streaming, tolerant parser for the attributes
   in §2, run against synthetic fixtures.
3. **`PlaylistRepository`.**
   - URL import with a size cap, an atomic file cache and a `ChannelIndex`.
   - A minimal import screen with the legal notice.
4. **`PlayerController`.**
   - One ExoPlayer: HLS + progressive/TS, `HardwareFirstCodecSelector`,
     memory-derived `PlaybackTuning`, `SurfaceView`, start/stop lifecycle.
   - Behind-live-window recovery and the error mapping in §3.
5. **Player screen.**
   - Full-screen video with channel up/down (D-pad Up/Down, CH±) and a
     settle delay.
   - A minimal info banner (number and name), plus the loading, buffering and
     error states with Retry and Next channel.
6. **Settings.** Playlist URL, last channel and last bandwidth estimate. A cold
   start resumes the last channel before the playlist is parsed.
7. **Metrics.** The debug overlay and Logcat output listed in `CLAUDE.md`, plus `reportFullyDrawn()`.
8. **Device facts.** Run the checklist in §7 and fill in the table in `CLAUDE.md`.

**Not in M1:** categories, logos (so no Coil yet), favorites, search, EPG and
the settings UI. The channel list overlay (a flat list in playlist order) was
moved into M1 at the user's request on 2026-12-08.

**Additions made in M1:** debug-only synthetic test channels (two playable test
patterns and three error cases) as a safe test mode while no authorized real
stream is available; per-channel `User-Agent`/`Referer` from `#EXTVLCOPT` and
`|header` suffixes; HLS fallback for extension-less URLs that turn out to be HLS.

**Progress (2026-12-08):**

| Item | State |
|---|---|
| Unit tests: parser, channel up/down wrap, zapping, error mapping, tuning, codec ordering, controller lifecycle, ViewModel, settings | 98 pass in CI |
| D-pad instrumented tests and a test-channel playback test on an API 34 TV emulator | 7 pass in CI (6 D-pad, 1 playback of the synthetic test channels) |
| Lint, release (R8) build | Pass in CI |
| Debug APK built in CI | `zumros-tv-debug-apk` artifact of the latest **Android** workflow run |
| Playback of a real authorized live stream | **Pending**: needs a playlist from the user |
| Everything "on the MITV-AXTU0" below, and the device facts in `CLAUDE.md` | **Pending**: needs the device and adb from the user's computer |

**Done when:**

- Unit tests pass: parser, channel index, channel up/down wrap, error mapping,
  tuning and codec ordering.
- Key-handling instrumented tests pass on an API 34 TV emulator.
- On the MITV-AXTU0:
  - The 1080p test stream plays at source resolution on a hardware decoder, with
    the decoder name logged.
  - 50 consecutive channel switches cause no crash and no LeakCanary report, and
    the heap returns to its baseline.
  - A 30-minute soak shows stable memory.
  - Cold start, channel-switch latency, rebuffering and dropped frames are recorded in §8 as the baseline.

### M1 follow-ups from the requirements confirmed on 2026-12-09

The channel-browsing and startup requirements in `CLAUDE.md` compared with the
current code:

| Requirement | Code today | Gap |
|---|---|---|
| Left-side channel list over live video | `ChannelBrowser` is a floating panel at the left (a sidebar until 2026-12-11); video keeps playing behind and around it | None. Categories, favorites, search, settings and the personalized order are reached from the panel (`docs/design.md`) |
| D-pad navigation, clear focus, playing marker distinct from focus | Done; D-pad tests in CI. The OK-key release bug found by the UI showcase is fixed, with regression tests in `TvFocusTest` | None |
| Resume the last successfully watched channel | Done (release-blocker fix R2): a channel is saved when its first video frame shows, or when its sound starts if it has no video. A tuned channel that never played is not saved. A late frame of an earlier load is ignored: every load has an id, and the engine checks which load a frame belongs to | None. Tests: `MainViewModelStartupTest`, `PlayerControllerTest` |
| Persist the last channel locally | Preferences DataStore, written as soon as the channel plays, not in `onStop`, so a killed process keeps it | None |
| Nothing configured → import screen | Done in M1. Since 2026-12-09: not signed in → the sign-in screen; no source → the Sources screen's empty state (§0) | None. Tests: `MainViewModelAccountTest`, `AccountScreensFocusTest` |
| Last channel gone after a refresh | Done (R2): the stream stops, nothing else is tuned, the saved channel is forgotten, and the channel panel opens with a notice naming the channel. Back from it, with nothing playing, leaves the app | None |
| Saved channel's URL changed in the playlist | Retunes to the new URL (PR #1 review fix H2) | None |

None of this has been tested on the MITV-AXTU0.

Each gap is fixed test-first: a failing `MainViewModelTest` or D-pad test comes
first.

## 7. Target-device measurement checklist

Run this at M1 and after any OS update on the device, and record the results in
`CLAUDE.md` → *Target device*.

```bash
adb connect <stick-ip>:5555
adb shell getprop ro.product.model
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk
adb shell getprop ro.config.low_ram
adb shell cat /proc/meminfo | head -3        # MemTotal, MemFree, MemAvailable
adb shell wm size
adb shell wm density
adb shell getevent -l                         # press each remote key; note the key codes
```

From a debug-only diagnostics screen in the app (M1):

- `ActivityManager.memoryClass`, `largeMemoryClass` and `isLowRamDevice`.
- `MediaCodecList(ALL_CODECS)`: each video decoder's name, MIME types,
  `isHardwareAccelerated`, max supported profile/level and size, and
  `FEATURE_TunneledPlayback`.
- `Display.supportedModes` and HDR capabilities.
- Whether `ACTION_OPEN_DOCUMENT` resolves to an activity.

During playback:

- `adb shell dumpsys meminfo <applicationId>` for PSS and Java heap.
- `adb shell dumpsys gfxinfo <applicationId>` for UI frame stats.

## 8. Performance records

Budgets are set from the M1 baseline. A change that breaks a budget is not done.

| Metric | Budget | M1 baseline | Latest |
|---|---|---|---|
| Cold start → first video frame (last channel) | — | — | — |
| Channel switch: last key press → first frame | — | — | — |
| Rebuffer count / total time, 30-min soak | — | — | — |
| Dropped frames, 30-min soak (1080p stream) | — | — | — |
| App PSS during playback | — | — | — |
| Java heap after 50 channel switches vs before | — | — | — |

### Tuning log

Record each tuned value (buffer durations, byte cap, cache sizes, settle delay,
tunneling) here with the date, the device, the measurement before and after, and the decision.

| Date | Setting | Value | Measurement | Decision |
|---|---|---|---|---|
| 2026-12-08 | Buffer durations, normal heap | min 15 s, max 30 s, start 1.5 s, after rebuffer 3 s | **None**: initial value | Below Media3's 50 s defaults to save heap; measure in M1 |
| 2026-12-08 | Buffer durations, `isLowRamDevice` | min 10 s, max 20 s, start 1.5 s, after rebuffer 3 s | **None**: initial value | Measure in M1 |
| 2026-12-08 | Buffer byte cap | heap/4 clamped to 16–64 MiB (low-RAM: heap/6, 12–32 MiB) | **None**: initial value | Check heap headroom with `dumpsys meminfo` during the soak |
| 2026-12-08 | Channel-zap settle delay | 350 ms | **None**: initial value | Tune against measured switch latency |
| 2026-12-08 | Buffering-indicator delay | 500 ms | **None**: initial value | |
| 2026-12-08 | Network retry backoff | 1 s, 2 s, 4 s, then error | **None**: initial value | |
| 2026-12-09 | Same-channel recovery | 1 retry per address, 1.5 s before the next address, stall 15 s, start 30 s, 10 reloads per recovery, budget restored after 30 s of playback | **None**: initial value | Tune on the device: a stall limit too short switches streams during ordinary rebuffering |
| 2026-12-08 | HTTP connect/read timeouts | 10 s / 10 s | **None**: initial value | |
| 2026-12-09 | Buffer profiles (K2) | Start / after a stall: low-latency 1.5 s / 3 s, balanced 3 s / 5 s (default), stable 4.5 s / 6 s. Min, max and byte cap unchanged | **None**: candidates | Compare switch latency and rebuffers per profile on the device, then choose |
| 2026-12-09 | HTTP timeouts (K4), replacing 10 s / 10 s | Playlists: connect 10 s, read 30 s, whole download 5 min. Streams: connect 10 s, read 15 s, no overall deadline | **None**: initial value | |
| 2026-12-09 | Server answers (K4) | 401/403: one retry after 5 s. 429/503: wait `Retry-After`, 2–30 s, else 5 s | **None**: initial value | Check with the user's real providers which answer their connection limit gives |
| 2026-12-08 | Tunneled playback | Off | Not measured | Per §4 |
