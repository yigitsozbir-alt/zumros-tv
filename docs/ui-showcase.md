# ZUMROS TV: UI showcase

These are screenshots of the real app, not mockups. They were taken from the
integrated code: Milestone 1 with the OK-key fix, plus the IPTV source and
channel management work.

Every screenshot is an unedited `adb exec-out screencap` of the running app. The
contact sheet puts them together. They were taken on 2026-12-09 by the
**UI showcase** GitHub Actions workflow:

- Run: [48262500844](https://github.com/yigitsozbir-alt/zumros-tv/actions/runs/48262500844)
- Commit: `8dacc5a`
- Branch: `claude/iptv-channel-management-rebased`

| | |
|---|---|
| Device | Android TV emulator, "AOSP TV on x86", API 34, software GPU (SwiftShader) |
| Screen | 1920×1080 px at 320 dpi, which is 960×540 dp: the canvas the app is designed for |
| Build | Release build (R8-minified) for the main flow; debug build only for shots 24–25 |
| Content | Synthetic test patterns served by a local test server. No real channels, playlists or streams |

> **Not captured on the Xiaomi Mi Stick (MITV-AXTU0).** The app has not been
> run on the physical device yet. On a real TV, colours, near-black tones and
> text sharpness may look different, and nothing here says anything about
> performance.

**What belongs to the video, not the app.** The following are burned into the
synthetic test video (`tools/generate-test-streams.sh`) and are not part of the
app's interface:

- the colour bars and the moving line;
- the timecode and frame counter at the top left;
- the captions "ZUMROS TEST 1080p HLS" and "ZUMROS TEST 720p MPEG-TS".

The app draws everything else: panels, text, buttons, focus borders and indicators.

## Contact sheet

![All screens on one sheet](screenshots/contact-sheet.png)

## Coverage

The capture script (`tools/showcase/capture.sh`) drives the M1 paths. The channel
management screens exist in this code, but the script doesn't open most of them yet.
Rows marked "not captured" are implemented and have emulator tests
(`docs/channel-management.md` section 6), but no screenshot.

| Screen | Status | Shots |
|---|---|---|
| Main / home screen | **No separate home screen exists, by design.** The app opens straight to full-screen video of the last channel, or to the import screen when nothing is configured yet | 01, 23 |
| Channel sidebar | Captured | 09, 10, 20, 21 |
| Categories | Captured as the sidebar's left column: Search, All channels, Favorites and the playlist's groups, each with a count. Only All channels is opened | 09, 20 |
| Channel selection and focused state | Captured | 10, 11, 16, 20, 21 |
| Search | Its entry in the category column is captured. **The search field and results are not captured** | 09 |
| Favorites | Its category is captured, empty. **Adding a favorite is not captured** | 09 |
| Channel options: favorite, hide, move, number, backup streams | **Not captured.** Only the hint "Hold OK or press Menu for channel options" is visible | 09 |
| Refresh | The button is captured; a refresh in progress is not | 09 |
| Xtream Codes sign-in | The Playlist URL / Xtream Codes choice is captured. **The sign-in form is not captured** | 01–06, 22 |
| Stream recovery: "Reconnecting to this channel", "Trying backup stream 2 of 3 for this channel" | **Not captured.** Shot 12 caught a recovery reload, but no indicator is visible in it | 12 |
| Full-screen video player | Captured | 08, 23 |
| Channel information | Captured: the info banner | 07, 11, 13 |
| Player controls | **No on-screen playback controls, by design.** Channels change with remote keys, and pause/seek (timeshift) is out of scope. While watching, the only on-screen buttons are Retry and Next channel on an error | 15, 16 |
| Settings | **NOT IMPLEMENTED** (planned for M3) | — |
| Loading states | Captured | 06, 13 |
| Buffering state | Captured | 14 |
| Empty states | Captured: no playlist yet, and a playlist without channels | 01, 05 |
| Error states | Captured: two playlist-import errors and four playback errors. **The "stream ended" error was not reached (12)** | 04, 05, 15–19 |
| Debug-only test mode and metrics | Captured (debug builds only) | 24, 25 |

## 1. Import screen

The import screen appears on first launch, and when the user chooses **Change
playlist**. A source is either a playlist address or an Xtream Codes sign-in.

### 01 · First launch: import screen with the keyboard open

![01](screenshots/01-first-launch-import.png)

No playlist is saved, so the app opens here. The address field takes the initial
focus, and Android TV's on-screen keyboard opens with it. The keyboard covers
the **Load playlist** button.

### 02 · Import screen after closing the keyboard

![02](screenshots/02-import-keyboard-closed.png)

After Back, the screen shows its full layout:

- a turquoise wordmark and the title;
- the legal notice: "use it only with playlists and streams you are authorized to watch";
- the source choice, **Playlist URL** or **Xtream Codes**, with Playlist URL selected;
- the field "Playlist address (M3U or M3U8)" with an `https://` placeholder;
- **Load playlist**.

The focused field has a turquoise border.

### 03 · Focus on Load playlist

![03](screenshots/03-import-load-focused.png)

The focused primary button is filled with the accent colour. This is the only
large turquoise fill the design allows.

### 04 · Import error: the playlist server can't be reached

![04](screenshots/04-import-error-unreachable.png)

The address uses the reserved `.invalid` domain, which never resolves. The error
appears in red under the button. The address stays in the field so it can be
corrected.

### 05 · Import error (empty state): the playlist has no channels

![05](screenshots/05-import-error-empty.png)

The test server answers with a valid M3U header and no entries.

### 06 · Loading the playlist

![06](screenshots/06-import-loading.png)

While the playlist downloads, the button is disabled and a progress indicator
says "Loading the playlist…". The test server delays its answer by 6 seconds so
that this state can be captured.

## 2. Watching

### 07 · Live channel with the info banner

![07](screenshots/07-player-banner.png)

After the import, the first channel plays at once. The banner along the bottom
shows:

- the channel number in turquoise;
- the name;
- the playlist group.

It hides after 4 seconds; Left, Right or Info shows it again. The channel is a
simulated live HLS stream with a sliding 30-second window.

### 08 · Full-screen video, no overlays

![08](screenshots/08-player-fullscreen.png)

The video fills the screen edge to edge, with nothing drawn over it.

### 23 · Restart: the last channel resumes

![23](screenshots/23-restart-resumes-channel.png)

After the app is stopped and started again, it goes straight to full-screen
video of the last channel. It doesn't load the playlist first. There is no
banner on this path, so the screen shows video only.

## 3. Channel sidebar

OK on full-screen video opens the channel sidebar over the video. The OK press
that opens it activates nothing in it.

### 09 · Sidebar, focused on the playing channel

![09](screenshots/09-channel-list.png)

**Header:**
- "Channels", with the open category and its count: "All channels · 20 channels".
- The **Refresh** and **Change playlist** buttons.

**Two columns:**
- Left, the categories: Search, All channels (20), Favorites (0), and the
  playlist's groups with their counts.
- Right, the channels of the open category, in the personal lineup's order:
  number, name and group.

**Footer:** "Hold OK or press Menu for channel options".

Focus starts on the playing channel. The focused row has a turquoise border and
tv-material's scale. The playing channel has its own marker: a turquoise bar and
number.

The panel is 1592 px wide, so only 328 px of video stays visible on the right.
See "Visual problems noticed".

### 10 · Focus moved; the playing marker stays

![10](screenshots/10-channel-list-focus.png)

After Down, the focus border is on channel 2, and the playing marker stays on
channel 1. Focus and the playing channel are never shown the same way.

### 11 · Channel 2 selected: the banner shows it

![11](screenshots/11-channel-switched.png)

OK on channel 2 closes the sidebar and switches channels. The banner shows the
new channel and "Loading channel" at once. Behind it is still the last frame of
channel 1, the 1080p pattern, because channel 2's first frame hasn't arrived
yet.

The contact sheet marks this shot "state not confirmed after capture".
- **Why:** the banner lasts only 4 seconds, and this one shot is checked after it
  is taken, from the UI hierarchy. On the emulator, that read finished after the
  banner had hidden.
- **The screenshot itself** shows the intended state.

### 20 · Sidebar reopened further down

![20](screenshots/20-channel-list-scrolled.png)

With channel 8 playing, the sidebar opens scrolled to channel 8 with focus on
it. Focus is restored by the channel's key, not by its position in the list.

### 21 · Focus on Change playlist

![21](screenshots/21-channel-list-change-playlist.png)

Moving up past the first row puts focus on **Change playlist** in the header.

### 22 · Change playlist

![22](screenshots/22-import-change-playlist.png)

**Change playlist** opens the import screen with the current address already
in the field. The screen is opaque, so the video is hidden, but the channel
keeps playing behind it.

## 4. Loading and buffering while watching

### 13 · Loading a channel

![13](screenshots/13-player-loading-channel.png)

Up on the remote switches to channel 3. The banner shows the new channel and a
"Loading channel" indicator at once. The previous channel's last frame stays on
screen underneath until the new channel's first frame arrives.

### 14 · Buffering

![14](screenshots/14-player-buffering.png)

On the "Slow connection" channel, the test server holds back segments, so
playback stalls. After half a second of stalling, a small panel with a
turquoise progress ring and "Buffering" appears in the centre. The video
behind it is the last frame decoded.

## 5. Playback errors

A failed channel shows a centred panel with:
- the channel number and name;
- the reason, in red;
- two buttons: **Retry**, which has the focus, and **Next channel**, which skips
  ahead.

When a channel has more than one address, the panel also says how many were
tried. Every channel in these shots has one address, so that line doesn't appear.

The panel appears only after stream recovery has given up
(`docs/channel-management.md` section 4). For a channel with one address, that
means a few retries first.

### 12 · The stream ended: error not reached

![12](screenshots/12-error-stream-ended.png)

Channel 2 is a 6-second MPEG-TS file, not a live stream, so it ends. The shot is
meant to show the "This stream has ended." panel. The script waited 30 seconds for
it, then took the screenshot anyway: the contact sheet marks it "state not
confirmed before capture".

**What it shows instead:**
- The 720p frame, drawn at its own 1280×720 size in the top-left corner, with
  black elsewhere.
- No app overlay. The UI hierarchy read just after the shot holds "Reconnecting
  to this channel".

**Why the error doesn't come:** on a channel with one address, recovery replays
an ended stream up to 10 times instead of once. See `docs/channel-management.md`
section 7.

**Why the frame isn't scaled:** not investigated. It appears while the same file
reloads. It may be an emulator effect, so it needs checking on the device.

### 15 · Server unreachable (Retry focused)

![15](screenshots/15-error-no-connection.png)

The channel's address is on the reserved `.invalid` domain. The focused
**Retry** button is filled with the accent colour.

### 16 · Focus on Next channel

![16](screenshots/16-error-next-focused.png)

After Right, **Next channel** has the focus: an unfilled button with a
turquoise border.

### 17 · Stream missing (HTTP 404)

![17](screenshots/17-error-unavailable.png)

### 18 · Unsupported format (DASH)

![18](screenshots/18-error-unsupported.png)

The app plays HLS, progressive HTTP and MPEG-TS. A DASH manifest is reported as
an unsupported format.

### 19 · Copy-protected stream (DRM)

![19](screenshots/19-error-protected.png)

The playlist entry carries a Widevine licence tag (`#KODIPROP`). The app reports
copy protection instead of trying to play it. DRM is out of scope.

## 6. Debug build only

Release builds contain none of this.

### 24 · Import screen with the test-channel button

![24](screenshots/24-debug-import-test-channels.png)

Debug builds add **Use built-in test channels**, with a note that these are
synthetic patterns and not real streams. The metrics overlay at the top right
is on in debug builds.

### 25 · Test mode with the metrics overlay

![25](screenshots/25-debug-test-mode-metrics.png)

A bundled test channel plays with a "Test mode" label in the banner.

The metrics overlay shows:
- startup and channel-switch times;
- rebuffers and dropped frames;
- errors;
- decoder and resolution;
- bandwidth estimate;
- memory class.

The figures come from the emulator and its `c2.goldfish.h264.decoder`, so they
mean nothing for the Mi Stick.

## Earlier finding: OK opened the import screen instead of the channel list

### x1 · OK on video activated Change playlist (fixed)

![x1](screenshots/x1-finding-ok-opened-import.png)

This screenshot is kept from the first M1 capture (run 48245681958, commit
`eaeceb9`).
- **What happened:** a single OK press on full-screen video was meant to open the
  channel list. Instead, the press reached **Change playlist** in the newly
  opened list, and the import screen opened.
- **Fix:** commit `77e4103`. `TvScreen` consumes the repeats and the release of
  any press it handled, whatever overlay has opened since.
- **Regression tests:** in `TvFocusTest`.
- **In this capture:** the script logged "OK opened the import screen 0 time(s)".

## Not implemented yet

These screens and elements do not exist in the app yet, so there are no
screenshots of them:

| Missing | Planned for |
|---|---|
| Channel logos. The playlist's `tvg-logo` is parsed but not shown, and Coil isn't added yet | M2 |
| Settings overlay | M3 |
| EPG: now/next in the banner and the sidebar | M4 |
| App icon and launcher banner | M5 |
| On-screen playback controls (pause, seek) | Not planned: timeshift is out of scope |
| A separate home screen | Not planned: the app is video-first |

## Visual problems noticed

In order of impact on the experience:

1. **The sidebar covers most of the video (09, 10, 20, 21).**
   - The panel is 1592 of 1920 px wide (796 of 960 dp), leaving a 328 px strip
     of video.
   - `docs/architecture.md` §1 says the sidebar must leave the video the main
     thing on screen. The M1 panel was about 880 px wide.
   - The categories column added that width.
   - **A design decision is needed.** Two examples: narrower columns, or
     categories shown only while their column has focus. This integration
     changed nothing.
2. **The "stream ended" error is not reached in 30 seconds (12).** This is a
   behaviour problem, not a drawing one. See shot 12 and
   `docs/channel-management.md` section 7.
3. **An unscaled frame during a recovery reload (12).** The 720p picture sits in
   the top-left corner over black. The cause is not known; check it on the
   device.
4. **The on-screen keyboard covers the Load button on first launch (01).** The
   first thing a new user sees is the keyboard hiding the screen's main action.
   Back closes the keyboard (02), but nothing on screen says so.
5. **The sidebar's footer hint is outside the safe area (09).**
   - "Hold OK or press Menu for channel options" sits at 1036–1064 px.
   - The 27 dp bottom margin ends at 1026 px, so a TV that overscans may cut it.
6. **The banner lets bright video show through (07, 11, 13).**
   - Its scrim is 85% opaque, so the test video's burned-in caption is clearly
     visible through it.
   - The text stays legible, but the banner looks busy over bright scenes.
7. **Rows are cut off at the panel's edges without a fade (20).** In 20, channel
   5 is hidden under the header except for its group caption.
8. **The old picture stays during a channel change (11, 13).**
   - The previous channel's last frame stays under the "Loading channel" banner.
   - That avoids a black flash, but it can look as if the old channel is still
     playing.
9. **Minor:**
   - Every playback error is in the error red, including informational ones
     such as "This stream has ended."
   - Debug builds only:
     - The metrics overlay overlaps the import screen's upper area (24).
     - It prints "0 kbit/s" when a stream declares no bitrate, where a dash
       would be clearer (25).

**Nothing else looked broken:**
- No clipped or overlapping text.
- No missing focus indicator.
- Focus and the playing channel were always visually distinct.
- The sidebar header and the banner start 48 dp in.

## Is it premium yet?

**Not yet.**

**What works:**
- A consistent, restrained dark palette with turquoise used sparingly.
- Large, legible type at 1080p.
- A clear focus state, kept separate from the playing-channel marker.
- Categories, favorites and search reached from the sidebar.
- Error panels with a way forward.
- A video-first flow that resumes the last channel straight away.

**What is missing:**
- Channel logos and now/next information.
- A sidebar that leaves the video in charge.
- Fixes for the problems above.

The final judgement has to be made on the Mi Stick at viewing distance (about
3 m). These emulator shots cannot replace that.

## How the screenshots were made

- **Workflow:** `.github/workflows/ui-showcase.yml`.
  - **When it runs:** on every push that touches the app or `tools/showcase/`,
    and on demand (**Actions → UI showcase → Run workflow**).
  - **What it does:** it builds the debug and release APKs and starts the same
    API 34, 1080p Android TV emulator as the instrumented tests.
  - **Signing:** the release APK is signed with a throwaway key that the job
    generates and then discards. No key is stored anywhere.
- **Test content:** `tools/showcase/serve.py` runs on the CI machine; the
  emulator reaches it at `10.0.2.2:8080`. It serves a 20-entry M3U playlist made
  only of the synthetic patterns in `app/src/debug/assets/testmode`:
  - a simulated live HLS channel and a 720p MPEG-TS file;
  - a slow channel whose late segments cause rebuffering;
  - entries for the error states: an address on the reserved `.invalid` domain,
    a 404, a DASH manifest, and a DRM-tagged entry;
  - 13 copies of the test pattern to make the list long enough to scroll.

  No real or third-party stream is involved.
- **Driving the app:** `tools/showcase/capture.sh` presses keys with
  `adb shell input dpad keyevent`: D-pad, OK and Back, the same keys a remote
  sends. It waits for each state to appear in the UI hierarchy before taking a
  screenshot, and `manifest.tsv` records whether each state was confirmed.
  - **Two workarounds, both on the import screen:**
    - The address is typed with `adb shell input text` while the on-screen
      keyboard is closed.
    - Focus leaves the address field with Tab instead of D-pad Down. Compose
      ignores D-pad keys that come from virtual input devices while a text
      field has focus, and adb's keys come from one.
  - A real remote's D-pad should not be affected. That has not been checked on
    the device yet.
- **Device log check:** the script keeps the emulator's whole Logcat in
  `logcat.txt`. The workflow then searches it for the test server's addresses
  and the test streams' file names, and reports the result in the run summary.
  - **Run 48262500844:** no stream or playlist address in 39,668 log lines.
  - **What the log covered:** six Media3 "Playback error" entries. Four were for
    the unresolvable `.invalid` host and two were HTTP 404s. Neither kind
    printed the address.
  - **What it didn't cover:** an Xtream source, and the device itself.
  - The full audit is in `docs/channel-management.md` section 2.
- **Contact sheet:** `tools/showcase/contact-sheet.py` (Pillow).

## Where to find the screenshots

- **In the repository:** `docs/screenshots/`. It holds:
  - the 1920×1080 PNGs;
  - `contact-sheet.png`;
  - `manifest.tsv`: the file, title and capture status of each shot;
  - `x1-finding-ok-opened-import.png`, from the first M1 capture.
- **As a download from GitHub Actions:** every **UI showcase** run uploads the
  artifact **`zumros-tv-ui-showcase`**, kept for 30 days. It contains:
  - the screenshots, the contact sheet and the manifest;
  - a UI hierarchy dump per shot;
  - the test server's log;
  - the device log.

  Open the run under the **Actions** tab, or use:

  ```bash
  gh run list --workflow "UI showcase" --limit 1
  gh run download <run-id> --name zumros-tv-ui-showcase
  ```

  The download is served from a GitHub storage host. A cloud session whose
  network doesn't allow that host can't fetch it.
