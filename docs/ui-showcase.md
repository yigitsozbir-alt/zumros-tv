# ZUMROS TV: UI showcase

> **These screenshots predate the accounts (2026-12-09).** The import screen in shots 01–06
> and 21–22 has since been replaced by sign-in and the Sources screen, and "Change playlist"
> by "Sources". The UI showcase workflow now signs in against a local Worker and captures the
> new flow (`docs/testing.md` §4); its `zumros-tv-ui-showcase` artifact holds the current
> shots. The playback, sidebar and search screens below are unchanged.

These are screenshots of the real app, not mockups. Every one is an unedited
`adb exec-out screencap` of the running app; the contact sheet puts them together. They
were taken on 2026-12-09 by the **UI showcase** GitHub Actions workflow
(run [48309659275](https://github.com/yigitsozbir-alt/zumros-tv/actions/runs/48309659275),
commit `be6f017`). That commit has the audit's release-blocker fixes, including the
single-column sidebar (K10).
- **Later commits:** they change no screen. 5007b94 passes the keyboard's insets to the
  sidebar as a parameter; on this emulator they are zero either way.
- **Shot 26's title:** in this run's manifest and contact sheet it ends "the results stay
  above it". The picture shows otherwise (section 4), and the title was corrected in
  c6b5947.
- **The keyboard's log:** the lines quoted under shot 26 come from the run on c6b5947
  ([48318400079](https://github.com/yigitsozbir-alt/zumros-tv/actions/runs/48318400079)).

| | |
|---|---|
| Device | Android TV emulator, "AOSP TV on x86", API 34, software GPU (SwiftShader) |
| Screen | 1920×1080 px at 320 dpi, which is 960×540 dp: the canvas the app is designed for |
| Build | Release build (R8-minified) for the main flow; debug build only for shots 29–30 |
| Content | Synthetic test patterns served by a local test server. No real channels, playlists or streams |
| Keyboard | The emulator's own TV keyboard. It is not the Mi Stick's keyboard and behaves differently from most (shot 26) |

> **Not captured on the Xiaomi Mi Stick (MITV-AXTU0).** The app has not been run on
> the physical device yet. On a real TV, colours, near-black tones and text sharpness
> may look different. Nothing here says anything about performance.

**What belongs to the video, not the app.** The colour bars, moving lines, the
timecode and frame counter at the top left, and the captions "ZUMROS TEST 1080p HLS" and
"ZUMROS TEST 720p MPEG-TS" are burned into the synthetic test video
(`tools/generate-test-streams.sh`). The app draws everything else: panels, text,
buttons, focus borders and markers.

## Contact sheet

![All screens on one sheet](screenshots/contact-sheet.png)

## Coverage

| Screen | Status | Shots |
|---|---|---|
| Main / home screen | **None, by design.** The app opens on full-screen video of the last channel, or on the import screen when nothing has been imported | 01, 23 |
| Channel sidebar | Captured | 09, 10, 20 |
| Categories | Captured: the selector at the top of the sidebar and the category panel beside it | 21, 25 |
| Favorites | Partly: Favorites is a category in the panel (21) and **Add to favorites** is in the channel options (24). A list with favorites in it is not captured | 21, 24 |
| Search | Captured, with and without the on-screen keyboard, and Back from it | 26, 27, 28 |
| Channel options | Captured | 24 |
| Focused channel and playing channel | Captured | 09, 10, 20, 25 |
| Full-screen video | Captured | 08, 23 |
| Channel information | Captured: the info banner | 07, 11, 13 |
| Player controls | **None, by design.** Channels change with remote keys; pause and seek (timeshift) are out of scope. The only buttons while watching are Retry and Next channel on an error | 15, 16 |
| Xtream Codes sign-in | Not captured. Its tab is visible on the import screen | 01 |
| Backup streams, number entry, moving a channel | Not captured. The options that open them are visible | 24 |
| Settings | **Not implemented** (planned for M3) | — |
| Loading | Captured | 06, 13 |
| Buffering | Captured | 14 |
| Empty states | Captured: no playlist yet, a playlist without channels | 01, 05 |
| Errors | Captured: two import errors and five playback errors | 04, 05, 12, 15–19 |
| "Unstable connection" notice (K3) | Captured, in the debug run | 30 |
| Debug-only test mode and metrics | Captured (debug builds only) | 29, 30 |

## 1. Import screen

It appears on first launch and from **Change playlist**. The address entered, or an
Xtream Codes sign-in, is the only place the app gets channels from.

### 01 · First launch

![01](screenshots/01-first-launch-import.png)

No playlist is saved, so the app opens here: a turquoise wordmark, the title, the legal
notice, the two sources (**Playlist URL** and **Xtream Codes**), the address field with
focus, and **Load playlist**.

### 02 · After Back

![02](screenshots/02-import-keyboard-closed.png)

The script presses Back to close the on-screen keyboard. In this run the keyboard had not
been drawn yet when shot 01 was taken, so 01 and 02 are the same picture.

### 03 · Focus on Load playlist

![03](screenshots/03-import-load-focused.png)

The focused primary button is filled with the accent colour, the only large turquoise
fill the design allows.

### 04 · The playlist server can't be reached

![04](screenshots/04-import-error-unreachable.png)

The address is on the reserved `.invalid` domain. The error is red, under the button,
and the address stays in the field.

### 05 · The playlist has no channels

![05](screenshots/05-import-error-empty.png)

### 06 · Loading the playlist

![06](screenshots/06-import-loading.png)

The button is disabled and a progress indicator says "Loading the playlist…". The test
server delays its answer by 6 seconds so that this state can be captured.

## 2. Watching

### 07 · Live channel with the info banner

![07](screenshots/07-player-banner.png)

After the import, the first channel plays. The banner shows the number in turquoise,
the name and the group, and hides after 4 seconds.

### 08 · Full-screen video

![08](screenshots/08-player-fullscreen.png)

### 23 · Restart: the last channel resumes

![23](screenshots/23-restart-resumes-channel.png)

After a restart the app goes straight to full-screen video of the last channel, without
loading the playlist first.

## 3. Channel sidebar (K10)

OK on full-screen video opens the sidebar over the video, which keeps playing.

### 09 · The sidebar, focused on the playing channel

![09](screenshots/09-channel-list.png)

- **Width:** a single column, 33 % of the screen (634 of 1920 px).
- **Scrim:** translucent, so the video shows through it.
- **Top:** "Channels", the **category selector** (the category shown, its channel count
  and ▾) and **Search** beside it.
- **Below:** the channels. A long name takes a second line.
- **Focus and playing marker:** focus starts on the playing channel. The focused row has a
  turquoise border and tv-material's scale. The playing channel has its own marker: a
  turquoise bar and number.

### 10 · Focus moved; the playing marker stays

![10](screenshots/10-channel-list-focus.png)

After Down, the focus border is on channel 2 and the playing marker stays on channel 1.

### 11 · Channel 2 chosen

![11](screenshots/11-channel-switched.png)

OK closes the sidebar and switches channels. The banner shows the new channel and
"Loading channel" at once. Behind it is still channel 1's last frame. The contact sheet
marks this shot "state not confirmed after capture": the banner lasts 4 seconds, and the
check after the capture finished about 9 seconds after the key press.

### 20 · Reopened further down

![20](screenshots/20-channel-list-scrolled.png)

With channel 8 playing, the sidebar opens scrolled to it, with focus on it. Focus is
restored by the channel's key, not its position.

### 21 · The category panel

![21](screenshots/21-channel-list-change-playlist.png)

- **Opening it:** Left reaches the category selector; OK on it opens the panel beside the
  sidebar, never over it.
- **What it holds:** **Refresh** and **Change playlist**, then every category with its
  count: All channels, Favorites, and the playlist's groups.
- **In this shot:** Up from the first category put focus on **Change playlist**.

### 22 · Change playlist

![22](screenshots/22-import-change-playlist.png)

The import screen opens with the current address in the field. It is opaque, so the video
is hidden, but the channel keeps playing behind it.

### 24 · Channel options

![24](screenshots/24-sidebar-channel-editor.png)

Menu, or a held OK, opens the options of the focused channel as a panel beside the
sidebar: favorites, hide, move, number, backup streams. Back closes it.

### 25 · A category chosen

![25](screenshots/25-sidebar-category.png)

Choosing **Error states** in the panel closes it. The selector now names the category and
its 3 channels, and focus is on its first channel.

## 4. Search

### 26 · Typing, with the on-screen keyboard open

![26](screenshots/26-sidebar-search-keyboard.png)

Left to the selector, Right to **Search**, OK. The search field appears under the
selector, which now reads "Search, 14 channels".

**The emulator's keyboard covers the bottom of the results.** It covers the right end of
the third and fourth results; the first two stay clear.

- **Why:** this keyboard tells the app nothing about where it is.
  - Its window fills the screen and is transparent.
  - Its content insets are the whole height (`mGivenContentInsets=[0,1080][0,0]` in the
    run's log).
  - So the app's keyboard insets are zero.
- **What the sidebar does:** it ends above a keyboard that gives its height. An emulator
  test with a keyboard over half the screen
  (`noChannelRowReachesUnderAKeyboardThatGivesItsHeight`) checks that no row reaches under
  it.
- **Still to check:** whether the Mi Stick's keyboard gives its height.

### 27 · Results with the keyboard closed

![27](screenshots/27-sidebar-search.png)

### 28 · Back from search

![28](screenshots/28-sidebar-search-closed.png)

Back closes search and returns focus to the channel that was focused before it, in the
category that was shown.

## 5. Loading and buffering while watching

### 13 · Loading a channel

![13](screenshots/13-player-loading-channel.png)

Up switches to channel 3. The banner shows it and "Loading channel" at once; the previous
channel's last frame stays underneath until the new one's first frame arrives.

### 14 · Buffering

![14](screenshots/14-player-buffering.png)

On the "Slow connection" channel the test server holds back segments. After half a second
of stalling, a small panel with a progress ring and "Buffering" appears.

## 6. Playback errors

A failed channel shows a centred panel with its number and name, the reason in red,
**Retry** (focused) and **Next channel**. Nothing switches channel on its own.

### 12 · The stream ended

![12](screenshots/12-error-stream-ended.png)

Channel 2 is a 6-second MPEG-TS file with a known length, so it ends; it gets one retry,
then this panel.

### 15 · Server unreachable

![15](screenshots/15-error-no-connection.png)

### 16 · Focus on Next channel

![16](screenshots/16-error-next-focused.png)

### 17 · Stream missing (HTTP 404)

![17](screenshots/17-error-unavailable.png)

### 18 · Unsupported format (DASH)

![18](screenshots/18-error-unsupported.png)

### 19 · Copy-protected stream (DRM)

![19](screenshots/19-error-protected.png)

## 7. Debug build only

Release builds contain none of this.

### 29 · Import screen with the test-channel button

![29](screenshots/29-debug-import-test-channels.png)

### 30 · Test mode with the metrics overlay

![30](screenshots/30-debug-test-mode-metrics.png)

A bundled test channel plays with a "Test mode" label in the banner. The metrics overlay
now also names the buffer profile (BALANCED: start 3000 ms, after a stall 5000 ms).

**The "Unstable connection" notice at the top is K3 at work.**
- The emulator's software decoder can't keep up with this 1080p channel: the overlay
  counts 10 rebuffers and 181 dropped frames.
- Three stalls in 60 seconds, with no backup stream, give this notice.
- The figures come from the emulator and mean nothing for the Mi Stick.
- On the emulator the stalls come from decoding, not the network, yet the notice says
  "connection".

## Visual problems noticed

In order of impact:

1. **The emulator's keyboard covers the bottom of the search results (26).** See shot 26.
   On the Mi Stick this depends on its keyboard. If that keyboard gives no height either,
   search needs another layout while it is open.
2. **The "Unstable connection" notice can blame the connection for a slow decoder (30).**
   It appeared because the emulator decodes in software. On the device, stalls from
   decoding should be rare with hardware decoders; check the wording against real stalls
   there.
3. **Rows are cut at the sidebar's edges without a fade (09, 20, 21, 24).**
   - A scrolled list shows half a row under the selector.
   - The bottom row is cut above the hint.
4. **Long names break awkwardly in the narrow column.** "Test pattern 1080p · copy" fills
   the first line and the number sits alone on the second (20, 21, 24). It is readable, but
   a long name's most telling part is often at its end.
5. **The banner lets bright video show through (07, 11, 13).** Its text stays legible,
   but it looks busy over bright scenes.
6. **The old picture stays during a channel change (13).** That avoids a black flash, but
   it can look as if the old channel is still playing.
7. **Minor:**
   - Every playback error is in the error red, even "This stream has ended".
   - Debug builds only:
     - the metrics overlay overlaps the import screen's top right (29);
     - it prints "0 kbit/s" when a stream declares no bitrate (30).

**Nothing looked broken.**
- No overlapping text, no missing focus indicator.
- Focus and the playing channel were always shown differently.
- The panels open beside the sidebar, never over it.
- The essential content stays inside the 48 dp / 27 dp safe margins.

**Earlier finding, fixed.** The Milestone 1 capture recorded OK on full-screen video
activating **Change playlist** instead of opening the channel list. That was fixed on
2026-12-09 (`TvScreen` consumes the rest of a press it handled; tests in `TvFocusTest`).
In this run OK opened the import screen 0 times, so the old screenshot of it is gone.

## Is it premium yet?

**Not yet, though closer.**

- **New since Milestone 1:**
  - The narrow translucent sidebar that leaves the video the main thing on screen.
  - A category selector and panel.
  - Search.
  - Channel options.
  - Two sources.
- **What still works as before:**
  - A restrained dark palette with turquoise used sparingly.
  - Large, legible type.
  - Clear focus kept apart from the playing marker.
  - Error panels with a way forward.
- **Still missing:**
  - Channel logos and now/next information, the richness a premium TV app is judged on
    (M2, M4).
  - Polish on the problems above.

The final judgement has to be made on the Mi Stick at about 3 m, which these emulator
shots can't replace.

## How the screenshots were made

- **Workflow:** `.github/workflows/ui-showcase.yml`.
  - **When:** on every push that touches the app or `tools/showcase/`, and on demand
    (**Actions → UI showcase → Run workflow**).
  - **What it does:** it builds the debug and release APKs and starts an API 34, 1080p
    Android TV emulator. The release APK is signed with a throwaway key that the job
    makes and then discards.
- **Test content:** `tools/showcase/serve.py` runs on the CI machine; the emulator
  reaches it at `10.0.2.2:8080`. Its 20-entry playlist uses only the synthetic patterns
  in `app/src/debug/assets/testmode`, in four groups:

  | Group | Channels |
  |---|---|
  | Test patterns | A simulated live HLS channel and a 6-second 720p MPEG-TS file |
  | Network conditions | A slow channel that rebuffers, and an address on `.invalid` |
  | Error states | A 404, a DASH manifest and a DRM-tagged entry |
  | Long list | 13 copies of the test pattern |
- **Driving the app:** `tools/showcase/capture.sh` presses keys with
  `adb shell input dpad keyevent`: D-pad, OK, Menu and Back, the keys a remote sends.
  - It waits for each state in the UI hierarchy before a screenshot, and
    `manifest.tsv` records whether each was confirmed.
  - It logs the keyboard's window and insets after shot 26.
  - On the import screen it types the address with `adb shell input text` while the
    keyboard is closed, and leaves the field with Tab: Compose ignores D-pad keys from
    adb's virtual device while a text field has focus. A real remote's D-pad should not
    be affected; not yet checked on the device.
- **Contact sheet:** `tools/showcase/contact-sheet.py` (Pillow).

## Where to find the screenshots

- **In the repository:** `docs/screenshots/`. It holds 1920×1080 PNGs,
  `contact-sheet.png`, and `manifest.tsv` (each shot's file, title and capture status).
- **From GitHub Actions:** every **UI showcase** run uploads the artifact
  **`zumros-tv-ui-showcase`**, kept for 30 days. It holds the screenshots, the contact
  sheet, the manifest, a UI hierarchy dump per shot and the test server's log:

  ```bash
  gh run list --workflow "UI showcase" --limit 1
  gh run download <run-id> --name zumros-tv-ui-showcase
  ```
