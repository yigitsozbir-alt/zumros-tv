# ZUMROS TV: UI showcase

These are screenshots of the real app, not mockups. Every one is an unedited
`adb exec-out screencap` of the running app, driven with the keys a remote sends; the contact
sheet only scales them down. They were taken on 2026-12-11 by the **UI showcase** GitHub
Actions workflow
(run [48852933791](https://github.com/yigitsozbir-alt/zumros-tv/actions/runs/48852933791),
commit `071a8bc`, the commit that was merged as the release of that day), and show the
interface as rebuilt on 2026-12-11 from the owner's design reference (`docs/design.md`).

| | |
|---|---|
| Device | Android TV emulator, "AOSP TV on x86", API 34, software GPU (SwiftShader) |
| Screen | 1920×1080 px at 320 dpi, which is 960×540 dp: the canvas the app is designed for |
| Build | The debug build, started so that it hides what only debug builds draw. Shots 46–47 show those; shots 01 and 48–52 start it the way release builds sign in, by pairing |
| Server | The real Worker, run on the CI machine with a throwaway database, and two accounts made up for the run |
| Content | Synthetic test patterns served by a local test server. No real channels, playlists or streams |

> **Not captured on the Xiaomi Mi Stick (MITV-AXTU0).** The app has not been run on the
> physical device yet. On a real TV, colours, near-black tones and text sharpness may look
> different, and the two entrance animations and the lists' movement cannot be judged from
> still pictures. Nothing here says anything about performance.

**What belongs to the video, not the app.** The colour bars, the moving lines, the timecode
and frame counter at the top left, and the captions "ZUMROS TEST 1080p HLS" and "ZUMROS TEST
720p MPEG-TS" are burned into the synthetic test video (`tools/generate-test-streams.sh`).
The app draws everything else: panels, text, buttons, focus borders and markers. The channel
names are the test playlist's, in English; every word the app itself shows is Turkish.

## Contact sheet

![All screens on one sheet](screenshots/contact-sheet.png)

## The reference's twelve screens

The owner's design reference (2026-12-11) holds twelve TV screens. Each is built as a
working screen, and this is where it is shown here.

| Reference screen | In the app | Shots |
|---|---|---|
| 01 Splash | The brand intro at launch | 01 |
| 02 Pairing | The code a TV shows for the administrator to approve, and what follows | 48, 49, 50 |
| 03 Player, clean | The full-screen picture with nothing over it | 08, 45 |
| 04 Floating channel panel | The channel panel at the left, over the playing picture | 09, 10, 20 |
| 05 Categories | The categories, in the same panel | 21, 22, 23 |
| 06 Bottom info banner | The banner, with the logo and the clock above it | 07, 11, 13, 50 |
| 07 Channel actions | A channel's dialog, its information and its number | 24, 25, 26 |
| 08 Search | Search on the panel's own keys | 29, 30, 31, 32 |
| 09 Favorites | A favourite added, and the Favoriler category | 27, 28 |
| 10 Settings | The five sections of Settings | 33–40, 44 |
| 11 Connection error | No network at the first start, and its return | 51, 52 |
| 12 Playback error | The error panel, for five causes | 12, 15–19 |

What the reference shows and the app leaves out on purpose (programme titles, channel logos,
settings that would do nothing) is listed in `docs/design.md` §7.

## What else is shown, and what is not

| Also shown | Shots |
|---|---|
| Sign-in with a password or a code. Debug builds only: release builds pair | 02–05 |
| Signed in before any source is shared: the empty state | 06 |
| Loading and buffering | 13, 14 |
| Focus and the playing channel, marked differently | 09, 10, 20, 30 |
| Sources and account, a one-time code for another device, sign-out | 41–43 |
| A restart resumes the last channel | 45 |
| What only debug builds draw: the test-channel button and the metrics | 46, 47 |

Not captured:

- **Moving a channel, its backup streams, a hidden channel.** The rows that open them are in
  shot 24. `ChannelManagementFocusTest` drives them on the emulator.
- **The touch layout for phones.** `PhoneLayoutTest` covers it; there are no pictures of it.
- **Stream recovery's notices** (a retry, a move to the channel's backup address), a source
  that fails to load, and the notice for a last channel that has gone from the playlist.
- **Anything that moves:** the entrance of a panel, a dialog, the banner and the top bar, a
  list while a key is held, and the intro at its own speed.

## 1. Launch

### 01 · The brand intro

![01](screenshots/01-intro.png)

The Z mark, the wordmark and a thin line of light under them, on the plum ground. The intro
plays once at each launch, in about a second, while the app starts underneath; it never
loops and never waits for the network (`docs/brand.md` §4). For this shot the system's
animation scale was set to 20 for one start, which stretches the intro to about 17 seconds,
and the picture was taken 15 seconds in, with the mark settled and the line grown. The app
was started the way release builds start, so the pairing screen of section 12 is what waits
under it.

## 2. Signing in with a password (debug builds)

Release builds never show this form: they pair, as in section 11. Debug builds keep it for
the tests and for this showcase.

### 02 · First launch

![02](screenshots/02-signin-first-launch.png)

The brand and the welcome at the left, the form at the right. Focus starts on
**Kullanıcı adı**. **Beni hatırla** is on by default. The note at the left says that the app
includes no channels and that the administrator adds only sources he is authorized to use.

### 03 · A code from another device

![03](screenshots/03-signin-code-mode.png)

The second tab asks for a one-time code that a signed-in device shows (shot 42). Choosing
the tab moves focus to the code field.

### 04 · Username and password typed

![04](screenshots/04-signin-filled.png)

The password shows as dots. Focus is on **Giriş yap**: a focused primary button is filled
with rose gold, the only large accent fill the design allows.

### 05 · Sign-in refused

![05](screenshots/05-signin-refused.png)

A wrong password. The message sits in a panel of its own above the button, in the error
colour; the username stays in its field and the password can be typed again.

## 3. Signed in, before any source

### 06 · The empty state

![06](screenshots/06-sources-empty.png)

Zümra is signed in, and the administrator has shared nothing yet. The screen says so in a
sentence, and focus is on **Tekrar kontrol et**. After this shot the script adds the test
playlist as the administrator, over the API, the way the panel does.

## 4. Watching

### 07 · The first channel, with the banner

![07](screenshots/07-player-banner.png)

**Tekrar kontrol et** finds the source, and its first channel plays by itself. The banner at
the bottom has the number in rose gold, the tile with the channel's first letter, the name,
the category, and a line of help. The logo and the clock stand at the top for as long as the
banner does. The clock shows Turkey's time: the shot was taken at
19:05 UTC and the clock reads 22:05, with the date under it.

### 08 · The picture alone

![08](screenshots/08-player-fullscreen.png)

A few seconds later the banner, the logo and the clock leave by themselves. Nothing of the
app is over the picture.

### 11 · A channel chosen from the panel

![11](screenshots/11-channel-switched.png)

OK on channel 2 in the panel (shots 09–10, in the next section): the panel closes, and the
banner names the new channel at once with **Kanal yükleniyor**. Its picture has not arrived
yet: the one behind the banner is still channel 1's.

### 12 · The stream ended

![12](screenshots/12-error-stream-ended.png)

Channel 2 is a six-second test file, so it ends. The error panel stands over the dimmed
picture: the channel, one plain sentence of what happened, **Tekrar dene** with focus, and
**Kanal listesi**. The app never moves to another channel by itself.

### 13 · Loading a channel

![13](screenshots/13-player-loading-channel.png)

Up changes channel, under the error panel too. The banner shows channel 3 at the key press,
with **Kanal yükleniyor** until its first frame.

### 14 · Buffering

![14](screenshots/14-player-buffering.png)

Channel 3 is served slowly on purpose. The indicator is a small card at the centre, shown
only after a short delay, so a brief pause draws nothing.

### 15 · The server can't be reached

![15](screenshots/15-error-no-connection.png)

Channel 4's address is on the reserved `.invalid` domain. Same panel, another sentence.

### 16 · Focus on Kanal listesi

![16](screenshots/16-error-channel-list-focused.png)

Right moves focus to the second button. The focused one carries the border; the primary
action keeps its rose-gold text.

### 17 · The stream is missing

![17](screenshots/17-error-unavailable.png)

The server answers 404 for channel 5.

### 18 · A format the app does not play

![18](screenshots/18-error-unsupported.png)

Channel 6 is a DASH manifest (CLAUDE.md, decision 7).

### 19 · A copy-protected stream

![19](screenshots/19-error-protected.png)

Channel 7 is tagged as DRM-protected. The app says that it cannot play it.

## 5. The channel panel

### 09 · The panel over the playing picture

![09](screenshots/09-channel-panel.png)

OK on the picture opens the panel at the left, about a third of the screen wide; the picture
goes on playing around and behind it. Its head has the category shown and the number of
channels, with Search and Settings at the right. Focus opens on the playing channel, which
also carries the playing marker: a rose-gold bar and number.

### 10 · Focus moved

![10](screenshots/10-channel-panel-focus.png)

Down moves focus to channel 2. The playing marker stays on channel 1: focus and the playing
channel are two different marks.

### 20 · Further down the list

![20](screenshots/20-channel-panel-scrolled.png)

The panel reopened while channel 8 plays. The list shows whole rows only, and the row in
focus is the playing one.

### 21 · The categories

![21](screenshots/21-categories.png)

Left from a channel shows the categories in the same panel, each with its number of
channels. The one being shown has the rose-gold name, and focus opens on it. **Favoriler**
is the second.

### 22 · Search and Settings

![22](screenshots/22-categories-search-focused.png)

Up from the first category reaches the two icons at the panel's head. Focus is on Search.

### 23 · A category chosen

![23](screenshots/23-category-chosen.png)

OK on **Error states**: the panel lists its three channels, and its head names the category.
The channels keep their own numbers.

## 6. A channel's actions

### 24 · The dialog

![24](screenshots/24-channel-options.png)

OK held on a channel opens its actions in a dialog over the dimmed picture: favourite,
hide, move, change the number, backup streams, information, cancel.

### 25 · Channel information

![25](screenshots/25-channel-info.png)

What the app knows about the channel. It shows no address.

### 26 · A new number

![26](screenshots/26-channel-number.png)

The number is typed on the dialog's own keys, so the system keyboard never opens. The line
under the field says what happens to the channel that has that number now.

## 7. Favourites

### 27 · A favourite added

![27](screenshots/27-favorite-added.png)

**Favorilere ekle** closes the dialog and returns focus to the channel, whose row now
carries a star.

### 28 · The Favoriler category

![28](screenshots/28-favorites.png)

A second channel was added the same way. Choosing **Favoriler** among the categories lists
the two.

## 8. Search

### 29 · Search opens

![29](screenshots/29-search-empty.png)

A wide panel with the field and the results at the left and the keys at the right: the
Turkish alphabet, Q, W and X, the digits, space, delete and clear. Focus opens on the first
key. The system keyboard is not used.

### 30 · "copy" typed

![30](screenshots/30-search-typed.png)

Four letters chosen with the D-pad. The results follow each key: number, name and category.
The playing channel's number is in rose gold.

### 31 · Focus on a result

![31](screenshots/31-search-result-focused.png)

Left from the keys enters the results. OK there plays the channel.

### 32 · Back from search

![32](screenshots/32-search-closed.png)

Back closes search and returns focus to the channel that had it before, in the list that
was open.

## 9. Settings

Only settings that work are here (`docs/design.md` §3.8).

### 33 · Görüntü

![33](screenshots/33-settings-display.png)

The sections at the left, the chosen section's rows at the right, each with a line that
says what the current value does. Focus opens on the section's name.

### 34 · A setting changed

![34](screenshots/34-settings-display-changed.png)

OK on **Görüntü oranı** moves it to its next value, **Doldur**, and the line under it says
what that value does. The section's name keeps its rose-gold colour while focus is among its
rows. The script then sets it back to **Sığdır**.

### 35 · Oynatma

![35](screenshots/35-settings-playback.png)

The buffer profile.

### 36 · Uygulama

![36](screenshots/36-settings-app.png)

The account and its sources, a refresh of the channel list with the time of the last one,
and the version.

### 37 · Cihaz

![37](screenshots/37-settings-device.png)

What the device reports about itself. Here it is the emulator; on the Mi Stick these rows
answer part of CLAUDE.md's table of device facts.

### 38 · Cihaz, further down

![38](screenshots/38-settings-device-decoders.png)

The hardware video decoders the device lists. `goldfish` is the emulator's.

### 39 · Tanılama

![39](screenshots/39-settings-diagnostics.png)

The connection, the server's host, the source and its channels.

### 40 · Tanılama, further down

![40](screenshots/40-settings-diagnostics-playback.png)

What is playing, and which of the channel's addresses is in use.

## 10. Sources and account

### 41 · The source that plays

![41](screenshots/41-sources.png)

**Kaynaklar ve hesap** in Settings opens this screen. The shared source is marked
**Oynatılıyor**. The account's rows are below it.

### 42 · A code for another device

![42](screenshots/42-sources-device-code.png)

**Başka bir cihazda giriş yap** shows a one-time code, for the second tab of another
device's sign-in (shot 03). The code in the picture belonged to the run's throwaway server.

### 43 · Sign-out asks first

![43](screenshots/43-sources-sign-out.png)

The question says what the device forgets and what stays with the account. Focus starts on
**Vazgeç**.

### 44 · Back in Settings

![44](screenshots/44-settings-after-sources.png)

Back returns to Settings, with focus on the row that opened the sources.

### 45 · A restart

![45](screenshots/45-restart-resumes-channel.png)

The app was stopped and started again. It is still signed in and plays the last channel at
once, without a screen in between. The shot is taken six seconds after the start, when the
banner has left.

## 11. What only debug builds show

### 46 · The test-channel button

![46](screenshots/46-debug-signin-test-channels.png)

Started without the showcase switch, a debug build's sign-in has one more button, for the
synthetic test channels bundled with debug builds. Release builds contain neither the
button nor the channels.

### 47 · Test mode and the metrics

![47](screenshots/47-debug-test-mode-metrics.png)

The banner says **Test modu**. The metrics overlay is in English, is drawn only by debug
builds and only over the picture, and sends nothing anywhere. Its numbers are the
emulator's and say nothing about the Mi Stick.

## 12. Pairing: what a release build shows first

The release APK has no password form. These shots start the debug build the way release
builds sign in; the screens and the requests are the same.

### 48 · The TV's code

![48](screenshots/48-pairing-code.png)

The logo, a title, where to type the code, the code in its frame, and the wait. The TV asks
the server every five seconds, for at most fifteen minutes. Nothing is typed on the TV. The
code in the picture belonged to the run's throwaway server.

### 49 · Approved

![49](screenshots/49-pairing-approved.png)

The script approved the code for Zümra's account over the API, as the panel's **Cihazlar →
TV eşleştir** does. The TV signs in by itself, greets her, and loads the channels.

### 50 · It plays

![50](screenshots/50-pairing-plays.png)

The TV opens the account's last channel: channel 8, watched earlier in this run on the
"other device". Favourites, numbers and the last channel come with the account.

## 13. No network

### 51 · No network at the first start

![51](screenshots/51-connection-none.png)

The script turned the emulator's network off in the system and installed the app afresh.
Started without a network, the app shows the connection screen instead of a code: a title,
a sentence that says what to check and that the app goes on by itself once the connection is
back, and **Tekrar dene** with focus.

### 52 · The network returns

![52](screenshots/52-connection-back.png)

The network was turned on again and no key was pressed. The screen left by itself, and the
TV shows its pairing code as in shot 48. This code, too, belonged to the run's throwaway
server.

## What the review found

Every shot of this run was looked at, at half size on sheets of four and at full size where
a detail mattered. A green run only says that each state was reached.

- **The picture at a change of channel, in other runs.** In several earlier runs shot 11
  fell on the first frame of channel 2, and the emulator drew that 720p frame at its own
  size in the top left corner, with channel 1's 1080p frame still around it. In this run
  shot 11 shows channel 1's picture, and shot 12 shows the 720p picture filling the screen.
  The app neither resizes nor redraws the picture at that moment, and the emulator decodes
  with its own `goldfish` decoder (shot 38), so it is most likely the emulator's; that is
  not proven. To be checked on the Mi Stick by changing between channels of different
  picture sizes (`docs/design.md` §8).
- **The intro over a debug build's sign-in form.** The form takes focus while the intro
  still plays above it. With the intro slowed to 17 seconds for the capture, the emulator's
  on-screen keyboard opened over it, so shot 01 now starts the app the way release builds
  start: their first screen has no text field. At its own speed the intro is over in about
  a second.
- **A reading of the screen is not the picture.** The banner lasts five seconds, and the
  hierarchy is read at another moment than a picture is taken. In the run of the commit
  before this one (`0e517ed`), shot 11's picture was taken an instant before the banner was
  drawn, and the run still recorded it as confirmed, because the hierarchy held the banner's
  text. In this run all four banner pictures (07, 11, 13, 50) show the banner. The script
  was changed after this run, and now asks the picture itself ("How the screenshots were
  made", below).
- **What stills cannot show:** the entrances of the panels, the dialog, the banner and the
  top bar, a list under a held key, and the colours on the TV itself.

## How the screenshots were made

- **Workflow:** `.github/workflows/ui-showcase.yml`.
  - **When:** on every push that touches the app, the server, the panel or `tools/showcase/`,
    and on demand (**Actions → UI showcase → Run workflow**).
  - **What it does:** it builds the debug APK against a local server, starts the real Worker
    on the CI machine with a throwaway database and secrets
    (`tools/integration/local-server.sh`), makes two accounts for the run
    (`tools/showcase/provision.py`), and starts an API 34, 1080p Android TV emulator.
  - **Why the debug build:** release builds refuse a server that speaks plain `http`, which
    the local Worker does. The build is started with `--ez showcase true`, which hides what
    only debug builds draw; shots 46–47 show those. For shots 01 and 48–52 it is started
    with `--ez pairing true` as well, which signs in the way release builds do
    (`PairingMode.kt`). Only a debug build reads either switch.
- **Test content:** `tools/showcase/serve.py` runs on the CI machine; the emulator reaches it
  at `10.0.2.2:8080`. Its 20-entry playlist uses only the synthetic patterns in
  `app/src/debug/assets/testmode`, in four groups:

  | Group | Channels |
  |---|---|
  | Test patterns | A simulated live HLS channel and a 6-second 720p MPEG-TS file |
  | Network conditions | A slow channel that rebuffers, and an address on `.invalid` |
  | Error states | A 404, a DASH manifest and a DRM-tagged entry |
  | Long list | 13 copies of the test pattern |
- **Driving the app:** `tools/showcase/capture.sh` presses keys with
  `adb shell input dpad keyevent`: D-pad, OK (held, for a channel's actions) and Back, the
  keys a remote sends. Nothing in the app is changed or stubbed.
  - It waits for each state in the UI hierarchy before a screenshot, and `manifest.tsv`
    records whether each was confirmed.
  - A state that lasts only seconds (the banner) cannot be waited for. Its hierarchy is read
    while three pictures are taken, and the first picture that itself shows the text where
    the hierarchy places it is kept (`tools/showcase/drawn.py`, with Pillow); without such a
    picture the shot is not recorded as ok. The pictures here are older than that check: they
    were taken one per state, and all four banner pictures were looked at.
  - The administrator's part is done over the API, as the panel does it: sharing the source
    after shot 06, and approving the TV's code after shot 48.
  - On the sign-in screen it types with `adb shell input keyboard text` while the on-screen
    keyboard is closed.
  - For shot 01 it sets the system's animation scale to 20 for one start, and puts it back.
  - For shots 51–52 it turns the emulator's network off and on in the system: Wi-Fi,
    mobile data and airplane mode first. An emulator stays online over its wired network, so
    the script then turns Ethernet off through the system's Ethernet service, waits until
    the system reports no default network, and turns everything on again before shot 52.
- **Contact sheet:** `tools/showcase/contact-sheet.py` (Pillow). It only scales the shots
  down.

## Where to find the screenshots

- **In the repository:** `docs/screenshots/`. It holds the 1920×1080 PNGs,
  `contact-sheet.png`, and `manifest.tsv` (each shot's file, title and capture status).
  `docs/screenshots/launcher/` holds the launcher check's four pictures of the app's icon
  and tile (`docs/testing.md` §5).
- **From GitHub Actions:** every **UI showcase** run uploads the artifact
  **`zumros-tv-ui-showcase`**, kept for 30 days. It holds the screenshots, the contact
  sheet, the manifest, a UI hierarchy dump per shot, and the logs of the test server and of
  the local Worker:

  ```bash
  gh run list --workflow "UI showcase" --limit 1
  gh run download <run-id> --name zumros-tv-ui-showcase
  ```
