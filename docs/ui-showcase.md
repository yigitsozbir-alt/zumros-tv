# ZUMROS TV: UI showcase (Milestone 1)

These are screenshots of the real app as it stands after Milestone 1. They are
not mockups. Every screenshot is an unedited `adb exec-out screencap` of the
running app (the contact sheet puts them together), taken on 2026-12-09 by the **UI showcase** GitHub Actions workflow
(run [48245681958](https://github.com/yigitsozbir-alt/zumros-tv/actions/runs/48245681958),
commit `eaeceb9`).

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

**What belongs to the video, not the app.** The colour bars, the moving line,
the timecode and frame counter at the top left, and the captions
"ZUMROS TEST 1080p HLS" and "ZUMROS TEST 720p MPEG-TS" are burned into the
synthetic test video (`tools/generate-test-streams.sh`). They are not part of
the app's interface. The app draws everything else: panels, text, buttons,
focus borders and indicators.

## Contact sheet

![All screens on one sheet](screenshots/contact-sheet.png)

## Coverage

| Requested screen | Status | Shots |
|---|---|---|
| Main / home screen | **No separate home screen exists, by design.** The app opens straight to full-screen video of the last channel, or to the import screen when no playlist has been loaded yet | 01, 23 |
| Channel list | Captured | 09, 10, 20, 21 |
| Categories | **NOT IMPLEMENTED** as browsing or filtering (planned for M2). Each row only shows its playlist group as a caption | — |
| Channel selection and focused state | Captured | 10, 11, 16, 20, 21 |
| Search | **NOT IMPLEMENTED** (planned for M3) | — |
| Favorites | **NOT IMPLEMENTED** (planned for M2) | — |
| Full-screen video player | Captured | 08, 23 |
| Channel information | Captured: the info banner | 07, 11, 13 |
| Player controls | **NOT IMPLEMENTED: there are no on-screen playback controls.** Channels are changed with remote keys, and pause/seek (timeshift) is out of scope. The only on-screen buttons while watching are Retry and Next channel on an error | 15, 16 |
| Settings | **NOT IMPLEMENTED** (planned for M3) | — |
| Loading states | Captured | 06, 13 |
| Buffering state | Captured | 14 |
| Empty states | Captured: no playlist yet, and a playlist without channels | 01, 05 |
| Error states | Captured: two playlist-import errors and five playback errors | 04, 05, 12, 15–19 |
| Debug-only test mode and metrics | Captured (debug builds only) | 24, 25 |

## 1. Import screen

The import screen appears on first launch and when the user chooses **Change
playlist**. The address entered is the only place the app gets channels from.

### 01 · First launch: import screen with the keyboard open

![01](screenshots/01-first-launch-import.png)

No playlist is saved, so the app opens here. The URL field takes the initial
focus, and Android TV's on-screen keyboard opens with it. The keyboard covers
the **Load playlist** button.

### 02 · Import screen after closing the keyboard

![02](screenshots/02-import-keyboard-closed.png)

After Back, the screen shows its full layout: a turquoise wordmark, the title,
the legal notice ("use it only with playlists and streams you are authorized to
watch"), the address field with an `https://` placeholder, and **Load
playlist**. The focused field has a turquoise border.

### 03 · Focus on Load playlist

![03](screenshots/03-import-load-focused.png)

The focused primary button is filled with the accent colour. This is the only
large turquoise fill the design allows.

### 04 · Import error: the playlist server can't be reached

![04](screenshots/04-import-error-unreachable.png)

The address uses the reserved `.invalid` domain, which never resolves. The
error appears in red under the button, and the address stays in the field so it
can be corrected.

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
shows the channel number in turquoise, the name, and the playlist group. It
hides after 4 seconds; Left, Right or Info shows it again. The channel is a
simulated live HLS stream with a sliding 30-second window.

### 08 · Full-screen video, no overlays

![08](screenshots/08-player-fullscreen.png)

The video fills the screen edge to edge, with nothing drawn over it.

### 23 · Restart: the last channel resumes

![23](screenshots/23-restart-resumes-channel.png)

After the app is stopped and started again, it goes straight to full-screen
video of the last channel. The playlist is not loaded first. There is no
banner on this path, so the screen shows video only.

## 3. Channel list

OK on full-screen video opens the channel list over the video.

### 09 · Channel list, focused on the playing channel

![09](screenshots/09-channel-list.png)

A dark panel on the left, about 880 px wide, lists the channels with their
number, name and group. The video keeps playing beside it. Focus starts on the
playing channel. The focused row has a turquoise border and tv-material's scale;
the playing channel has its own marker, a turquoise bar and number.

### 10 · Focus moved; the playing marker stays

![10](screenshots/10-channel-list-focus.png)

After Down, the focus border is on channel 2 while the playing marker stays on
channel 1. Focus and the playing channel are never shown the same way.

### 11 · Channel 2 selected: the banner shows it

![11](screenshots/11-channel-switched.png)

OK on channel 2 closes the list and switches channels. The banner shows the
new channel and "Loading channel" at once. Behind it is still the last frame of
channel 1, the 1080p pattern, because channel 2's first frame hasn't arrived
yet.

The contact sheet marks this shot "state not confirmed after capture". The
banner lasts only 4 seconds, so this one shot is checked after it is taken,
from the UI hierarchy. On the emulator that read finished about 6 seconds after
the key press, when the banner had already hidden. The screenshot itself shows
the intended state.

### 20 · Channel list reopened further down

![20](screenshots/20-channel-list-scrolled.png)

With channel 8 playing, the list opens scrolled to channel 8 with focus on it.
Focus is restored by the channel's key, not by its position in the list.

### 21 · Focus on Change playlist

![21](screenshots/21-channel-list-change-playlist.png)

Moving up past the first row puts focus on **Change playlist** in the panel
header.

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

A failed channel shows a centred panel with the channel number and name, the
reason in red, and two buttons. Focus starts on **Retry**. **Next channel**
skips ahead.

### 12 · The stream ended

![12](screenshots/12-error-stream-ended.png)

Channel 2 is a 6-second MPEG-TS file, not a live stream, so it ends.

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

The playlist entry carries a Widevine licence tag (`#KODIPROP`), so the app
reports copy protection instead of trying to play it. DRM is out of scope.

## 6. Debug build only

Release builds contain none of this.

### 24 · Import screen with the test-channel button

![24](screenshots/24-debug-import-test-channels.png)

Debug builds add **Use built-in test channels**, with a note that these are
synthetic patterns and not real streams. The metrics overlay at the top right
is on in debug builds.

### 25 · Test mode with the metrics overlay

![25](screenshots/25-debug-test-mode-metrics.png)

A bundled test channel plays with a "Test mode" label in the banner. The
metrics overlay shows startup and channel-switch times, rebuffers, dropped
frames, errors, decoder, resolution, bandwidth estimate and memory class. The
figures come from the emulator and its `c2.goldfish.h264.decoder`, so they
mean nothing for the Mi Stick.

## Finding: OK opened the import screen instead of the channel list

### x1 · OK on video activated Change playlist

![x1](screenshots/x1-finding-ok-opened-import.png)

This screenshot records a bug rather than a design state. **It has been fixed
since this capture** (see the first item under "Visual problems noticed").
- **What happened:** a single OK press on full-screen video should have opened
  the channel list. Instead, the import screen opened, which is what **Change
  playlist** in that list does.
- **The capture script's response:** it pressed Back, retried, and logged the
  event. The channel list shots (09–11) come from the retry.
- **Background:** see the first item under "Visual problems noticed" below.

## Not implemented yet

These screens and elements do not exist in the app yet, so there are no
screenshots of them:

| Missing | Planned for |
|---|---|
| Category browsing or filtering (groups are shown only as row captions) | M2 |
| Favorites: toggle and list | M2 |
| Channel logos | M2 |
| Search overlay | M3 |
| Settings overlay | M3 |
| Playlist management beyond replacing the address | M3 |
| EPG: now/next in the banner and the list | M4 |
| App icon and launcher banner | M5 |
| On-screen playback controls (pause, seek) | Not planned: timeshift is out of scope |
| A separate home screen | Not planned: the app is video-first |

## Visual problems noticed

In order of impact on the experience:

1. **OK on full-screen video can activate a control in the channel list
   (a bug, see shot x1).**
   - **What happened:** in three of the four complete capture runs, pressing OK
     on video did not open the channel list. The press reached **Change
     playlist** in the list, so the import screen opened instead.
   - **Likely cause (from reading the code):**
     - The list opens on the key press. Its release then goes to whichever
       control has focus in the newly opened list, because tv-material's
       `Surface` clicks on release.
     - `TvScreen.handleRemoteKey` only consumes the release when the screen
       state it last drew had no overlay open.
   - **Why it matters on the device:** a real remote holds the key down longer
     than adb does. That leaves more time for the list to appear before the
     release, so the bug may be more frequent there.
   - **Status: fixed on 2026-12-09, after this capture.** `TvScreen` now
     remembers each press whose key-down it handled, and consumes that press's
     repeats and release whatever has opened since. Regression tests in
     `TvFocusTest` send the release only after the list has opened and taken
     focus, including a held OK. The screenshots on this page predate the fix.
2. **The on-screen keyboard covers the Load button on first launch (01).** The
   first thing a new user sees is the keyboard hiding the screen's main action.
   Back closes the keyboard (02), but nothing on screen says so.
3. **The banner lets bright video show through (07, 11, 13).**
   - Its scrim is 85% opaque, so the test video's burned-in caption is clearly
     visible through it.
   - The text stays legible: the grey group text measures 4.9:1 over white
     video, against 7.6:1 over black, which is still above the 4.5:1 minimum.
   - But the banner looks busy over bright scenes.
4. **The banner and the list look bare.**
   - No logos, no clock and no now/next. These are not implemented yet (M2,
     M4).
   - The full-width banner carries only a channel name and a group.
   - The list is a flat run of names, so twenty identical-looking rows are hard
     to scan.
5. **Channel-list rows are cut off at the panel's edges without a fade (09,
   20).**
   - Row 9 is cut by the bottom of the screen.
   - In 20, row 5 is half hidden under the header.
   - The cut rows at the bottom also reach below the 27 dp safe margin.
6. **The old picture stays during a channel change (13).** The previous
   channel's last frame stays under the "Loading channel" banner. That avoids a
   black flash, but it can look as if the old channel is still playing.
7. **The import screen is plain (01–06).**
   - Small wordmark, no logo, a lot of empty space.
   - Nothing explains to a newcomer what an M3U address is.
   - It works, but it doesn't make a strong first impression.
8. **The video beside the channel list is not dimmed (09, 10, 20).** Bright,
   saturated video right next to the panel competes with the list for
   attention.
9. **Minor:**
   - Every playback error is in the error red, including informational ones
     such as "This stream has ended."
   - Debug builds only:
     - The metrics overlay overlaps the import screen's upper area (24).
     - It prints "0 kbit/s" when a stream declares no bitrate, where a dash
       would be clearer (25).

**Nothing looked broken.**
- No clipped or overlapping text.
- No missing focus indicator.
- Focus and the playing channel were always visually distinct.
- Essential content stays inside the 48 dp / 27 dp safe margins: the list
  header and the banner both start 48 dp in.

## Is it premium yet?

**Not yet.** The foundation is right, but the screens are not premium.

**What already works:**
- A consistent, restrained dark palette with turquoise used sparingly.
- Large, legible type at 1080p.
- An unmistakable focus state that is kept separate from the playing-channel
  marker.
- Clear error panels with a way forward (Retry, Next channel).
- A video-first flow that resumes the last channel straight away.

**What is missing:**
- The visual richness a premium TV app is judged on: channel logos,
  now/next information, categories and favourites. These are planned for M2
  and M4.
- Polish on the issues above: the OK bug, the keyboard covering the first
  screen's action, the see-through banner, and the clipped list edges.

As it stands, it looks like a tidy, well-made utility rather than a premium
product. The final judgement has to be made on the Mi Stick at viewing distance
(about 3 m), which these emulator shots cannot replace.

## How the screenshots were made

- **Workflow:** `.github/workflows/ui-showcase.yml` runs on every push that
  touches the app or `tools/showcase/`, and on demand (**Actions → UI showcase →
  Run workflow**). It builds the debug and release APKs and starts the same API
  34, 1080p Android TV emulator as the instrumented tests. The release APK is
  signed with a throwaway key that the job generates and then discards; no key
  is stored anywhere.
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
- **Contact sheet:** `tools/showcase/contact-sheet.py` (Pillow).

## Where to find the screenshots

- **In the repository:** `docs/screenshots/`. It holds 1920×1080 PNGs,
  `contact-sheet.png` and `manifest.tsv` (the file, title and capture status of
  each shot).
- **As a download from GitHub Actions:** every **UI showcase** run uploads the
  artifact **`zumros-tv-ui-showcase`**, kept for 30 days. It contains the
  screenshots, the contact sheet, the manifest, a UI hierarchy dump per shot
  and the test server's log. Open the run under the **Actions** tab, or use:

  ```bash
  gh run list --workflow "UI showcase" --limit 1
  gh run download <run-id> --name zumros-tv-ui-showcase
  ```
