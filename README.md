# ZUMROS TV

A native Android TV app for watching live television from an M3U/M3U8 playlist
that **you** import. Its primary target is the Xiaomi Mi Stick (MITV-AXTU0,
Android TV OS 14); it runs on Android TV 9 (API 28) and later.

> **Legal use only.** ZUMROS TV ships no channels, playlists or stream addresses.
> Use it only with playlists and streams you are authorized to watch.

There are no accounts, subscriptions, backend or analytics. The app connects only
to the playlist, stream and EPG addresses in the playlist you import.

## Status: Milestone 1 (playback core)

| Area | State |
|---|---|
| M3U/M3U8 import from a URL, parsing, validation | Implemented, unit-tested |
| HLS, progressive HTTP and MPEG-TS playback (Media3 ExoPlayer) | Implemented; the built-in 1080p HLS and 720p MPEG-TS test channels play on an API 34 TV emulator in CI |
| Channel up/down, channel list overlay, info banner | Implemented; D-pad tests pass on an API 34 TV emulator in CI |
| Loading, buffering and error states (Retry / Next channel) | Implemented, unit-tested |
| Debug-only metrics (startup, channel switch, rebuffers, dropped frames, errors) | Implemented |
| Testing on the MITV-AXTU0 | **Not done yet**: needs the physical device |
| Playback of a real, authorized live stream | **Not done yet**: needs an authorized playlist |

Emulator results show that the pipeline works. They say nothing about
performance or hardware decoding on the Mi Stick. No performance figures exist yet. They will be recorded in
[`docs/architecture.md`](docs/architecture.md) §8 once measured on the device.

## Get the debug APK

Every push builds a debug APK in GitHub Actions; this container and your
computer need no Android SDK for that.

1. Open the repository's **Actions** tab and pick the latest **Android** run on your branch.
2. Download the **zumros-tv-debug-apk** artifact. It is a zip containing `app-debug.apk`.

With the GitHub CLI:

```bash
gh run list --workflow Android --branch <branch> --limit 1
gh run download <run-id> --name zumros-tv-debug-apk
```

The debug APK is signed with the Android debug key, which is fine for sideloading
onto your own device. There is no release signing in the repository.

## Install on the Mi Stick (or any Android TV)

1. On the TV: **Settings → Device Preferences → About**, select **Build** seven
   times to enable developer options.
2. **Settings → Device Preferences → Developer options**: turn on **USB debugging**
   (on Android TV this also allows network debugging).
3. Find the stick's IP address under **Settings → Network & Internet**.
4. From a computer on the same network, with Android platform-tools installed:

```bash
adb connect <stick-ip>:5555        # accept the prompt on the TV the first time
adb install -r app-debug.apk
adb shell am start -n tv.zumros.app/.MainActivity
```

ZUMROS TV then appears in the TV's app row.

## Using it

- **First run:** enter your playlist address (`http://` or `https://`) with the
  on-screen keyboard and choose **Load playlist**.
- **Debug builds** also offer **Use built-in test channels**. These are synthetic
  test patterns bundled only in debug builds: a 1080p HLS stream, a 720p MPEG-TS
  file and three entries that trigger the error states (missing stream,
  unsupported DASH, DRM). They are not real streams and prove nothing about
  real-world playback.

| Key | On full-screen video |
|---|---|
| Up / CH+ | Next channel (wraps around) |
| Down / CH− | Previous channel (wraps around) |
| OK / Menu | Open the channel list, focused on the playing channel |
| Left / Right / Info | Show the channel banner |
| Back | Close the open overlay, otherwise leave the app |

In the channel list, **Change playlist** returns to the import screen.

## Diagnostics (debug builds only)

A metrics overlay in the top-right corner shows startup time, channel-switch
latency, rebuffers, dropped frames, errors, the active decoder and the video
format. The same values go to Logcat, along with a one-time device report
(memory class, video decoders, display modes):

```bash
adb logcat -s ZumrosMetrics ZumrosDevice
```

Log lines never contain playlist or stream addresses. Release builds measure
nothing.

## Build locally (optional)

Requirements: JDK 21 and an Android SDK with platform 37.2 (`ANDROID_HOME` set or
`local.properties` with `sdk.dir`).

```bash
./gradlew testDebugUnitTest          # JVM unit tests
./gradlew lintDebug                  # Android lint
./gradlew assembleDebug              # app/build/outputs/apk/debug/app-debug.apk
./gradlew connectedDebugAndroidTest  # D-pad tests; needs an Android TV emulator or device
```

To regenerate the debug test channels: `tools/generate-test-streams.sh`
(ffmpeg with libx264 and drawtext).

## Project documents

- [`CLAUDE.md`](CLAUDE.md): requirements, decisions, rules and the dependency allowlist.
- [`docs/architecture.md`](docs/architecture.md): architecture, milestones, the
  device measurement checklist and performance records.
- [`docs/ui-showcase.md`](docs/ui-showcase.md): screenshots of every implemented
  screen and state, taken on an Android TV emulator, plus what is not implemented
  yet and the visual problems found. Each **UI showcase** workflow run also
  uploads them as the `zumros-tv-ui-showcase` artifact.
- `.claude/skills/`: vendored Android agent skills (MIT), see
  `.claude/skills/ANDROID_SKILLS_ATTRIBUTION.md`.
