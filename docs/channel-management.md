# Sources and channel management

ZUMROS TV is a player, not a provider. Users bring a source they are authorized to use.
The app bundles no channels and runs no backend that collects or distributes them.

**Status (2026-12-09):** implemented on the branch `feature/iptv-channel-management`,
including same-channel stream recovery (section 4).
- **Tested:**
  - JVM unit tests.
  - Emulator tests in CI: D-pad focus and the Android Keystore.
- **Not tested:**
  - On the MITV-AXTU0.
  - With a real Xtream Codes provider.
  - With a real remote. A real remote matters most for holding OK and for the on-screen keyboard.

## 1. Sources

There is one active source at a time. Each source keeps its own channel lineup (section 3),
so switching back to an earlier source restores its custom numbers, favorites and
hidden channels.

### Playlist URL (M3U/M3U8)

- Unchanged from Milestone 1: an `http://` or `https://` address, downloaded with the
  existing size limit (20 MB) and parsed line by line.
- The parser now also reads `tvg-chno`, the playlist's own channel number (1–99 999).
  When present and unique, it is the channel's number until the user renumbers.

### Xtream Codes sign-in

The user enters a server address, a username and a password. Only live TV is supported.

**Validation, before any request**
- Server:
  - `http://` is added when no scheme is typed.
  - A pasted `player_api.php`, `get.php`, `xmltv.php` or `panel_api.php`, a query
    string or embedded credentials are removed.
  - An address without a host, or one containing spaces, is refused.
- Username and password:
  - Both are required.
  - They may not contain spaces or control characters.
  - Each has a length cap.

**Sign-in, through the provider's `player_api.php`**

| Answer | Result |
|---|---|
| `auth` is not `1` | "The server didn't accept this username and password." |
| `status` is `Expired`, or `exp_date` is in the past | "This account has expired." |
| Any other non-`Active` status | "This account is disabled." |
| Not an Xtream answer (no `user_info`, not JSON) | "The server didn't answer like an Xtream Codes server." |

- **Channel list:** `get_live_categories` and `get_live_streams` are read as a stream, with
  byte limits, and written into the same playlist cache as an M3U file. Categories become
  groups. The provider's `num` becomes the channel number.
- **Stream format:** HLS (`.m3u8`) when the account allows it, otherwise MPEG-TS (`.ts`).

**No credential on disk outside the encrypted file**
- The cached playlist holds `xtream:///live/<stream id>` placeholders instead of stream
  addresses.
- The real address, `<server>/live/<username>/<password>/<id>.<ext>`, is built in
  memory only when a channel is played.
- The last-channel setting stores the placeholder.

### Switching and refreshing

- Signing in to Xtream, or importing a playlist URL, replaces the active source.
  Leaving Xtream (importing a URL, or the debug test channels) deletes the stored Xtream
  sign-in.
- Only the active source's playlist cache is kept. Lineup files are kept per source, so an
  earlier source's arrangement returns when it is loaded again.
- **Refresh** in the channel list reloads a URL or Xtream source. The built-in test
  channels have no Refresh.
- A source older than 24 hours is refreshed once at app start, after playback has started
  from the cache. There is no background work.
- A failed refresh keeps the current channels and shows a notice.
- Starting another source (a playlist URL, an Xtream sign-in or the test channels)
  cancels a running refresh, including the one at app start. A refresh that has already
  downloaded checks after every step that the source is still the one it started from,
  and writes nothing (settings, Xtream sign-in, lineup, channel list) if it is not. The
  writes of a source switch and of a refresh never interleave.
- An interrupted download or sign-in never mixes sources: each source has its own cache
  file (`playlist-<hash>.m3u`). The cache of the previous source is deleted only after
  the switch succeeds.

## 2. Credential storage

- **File:** the Xtream server, username, password and stream format are stored in one file,
  `noBackupFilesDir/xtream-account.bin`, which is not included in backups.
- **Encryption:** AES-256-GCM with a fresh nonce on every save. The file header is
  authenticated, so a tampered, truncated or foreign file is rejected.
- **Key:** an AES key generated inside the Android Keystore (alias `zumros-xtream-account`).
  It never leaves the Keystore.
- **Unreadable file:** if it can't be read (key lost after a restore, file damaged), the app
  opens the Xtream form and asks the user to sign in again. It never falls back to plain
  text.
- **Elsewhere:** settings, playlist caches and lineup files hold no credentials. Cache and
  lineup file names are hashes, not addresses.
- **In memory:** `toString()` of the account, the form fields and playback requests
  prints `<redacted>` in place of the password and the stream address.

**Known limitation:** an Xtream stream address contains the password, as the Xtream protocol requires.
- App code doesn't log addresses.
- Media3's own error messages can include a failing stream address and reach Logcat. That
  path has not been audited.
- Logcat is readable over adb, not by other apps.

## 3. Channel lineup

The lineup is the user's arrangement of one source's channels.

- **Number:** unique, from 1 to 99 999; gaps are allowed. Channel up/down and the list follow the numbers.
- **Change number:** giving a channel a number that another channel holds shifts that channel
  and its consecutive neighbours one step towards the number the moved channel left,
  stopping at the first free number. In a gapless list this is a plain "move to position":
  moving channel 15 to 1 makes channels 1–14 become 2–15.
- **Move:** Up/Down in move mode swaps numbers with the neighbour in the list being shown.
- **Favorites and hidden channels:** flags per channel.
  - Hidden channels leave every list except **Hidden**, and channel up/down skips them.
  - Nothing is deleted.
- **Restore playlist order:** returns to the playlist's own numbering, after a confirmation.
  Favorites and hidden channels stay.
- **Refresh merge:**
  - Customisations are keyed by channel key (`tvg-id`, otherwise the stream address), so
    they survive a refresh.
  - New channels follow the highest number.
  - A channel missing from the new playlist keeps its number reserved, and its favorite
    and hidden flags, until it returns. Up to 2 000 such entries per kind are kept.
- **Zapping:**
  - Channel up/down stays in the category the channel was chosen from: All, Favorites or
    a group.
  - It wraps at the ends.
  - A channel chosen from search or Hidden zaps through All.
- **Storage:** one small text file per source in `filesDir/lineup/`, named by a hash of the
  source.
  - Edits are saved 1 s after the last change, and at once when the app stops or the source
    changes.
  - Edits copy flat arrays, so holding a key on a very long list stays cheap.

## 4. Stream recovery: same channel only

When the playing stream fails or stalls, the app retries it and then tries **other addresses
of the same channel**. It never switches to another channel. Through the whole recovery
the channel key, number, favorite flag, hidden flag and position stay the same, and the
banner and list keep showing that channel.

### Where a channel's other addresses come from

What the provider data actually contains:
- **M3U:** each entry is one `#EXTINF` line and one address. No standard attribute says
  that two entries are the same channel.
  - Entries that share a `tvg-id` are often HD/SD, regional or +1 versions. They are
    already kept as separate channels, keyed by address.
  - Names are no better: "Nova 1" and "Nova 1 +1" are different channels.
- **Xtream Codes:** each channel is one `stream_id`.
  - The same stream id is served in every format the account declares in
    `allowed_output_formats` (`m3u8`, `ts`). This is the only place where provider data
    guarantees the same channel at another address.
  - `epg_channel_id` is shared by versions of a channel, like `tvg-id`.
  - `direct_source` and the `server_info` ports and hosts are not used. They are not
    guaranteed to be authorized for the account, and they would send the sign-in to
    another address.

So alternatives come only from these places. Nothing is invented, scraped or fetched from us.

| Alternative | Added | Why it is the same channel |
|---|---|---|
| Xtream: the same stream id in the other declared format | Automatically | Same stream id, same server, same account |
| Another entry of the same playlist | Only when the user links it | The user confirms it. Entries with the same `tvg-id`, or the same name apart from case, punctuation and quality words (HD, FHD, SD, 4K, backup…), are **suggested**, never linked on their own |
| An address the user types | Only by the user | The user enters it for this channel. It must be `http://` or `https://`. One that contains the Xtream sign-in is refused |

- **Order tried:**
  1. The channel's own address, or the address that last worked for it in this session.
  2. The Xtream other format.
  3. Linked backups, in the order they were added.
- **Limits:** at most 4 linked backups per channel, and 8 addresses per channel in all.

### Policy

The values are `RecoveryPolicy` defaults, set in code. No settings screen changes them yet.
They should be tuned with measurements on the device, like the other timings in `CLAUDE.md`.

| Failure | Response |
|---|---|
| Network error, or a stall | Retry the same address once after 1 s, then the next address after 1.5 s. The last address left retries after 1, 2 and 4 s, as before |
| Refused, HTTP 401 or 403 (K4) | Retry once after **5 s**, then the next address, also after 5 s: a provider may still count the connection just closed, after a quick change of channel, against its limit. On the last address the error says the server refused the channel |
| Gone, HTTP 404 or 410 (K4) | The next address after 1.5 s, without asking this one again. On the last one the "not available" error shows at once |
| Busy, HTTP 429 or 503 (K4) | Wait as long as the server's `Retry-After` asks, kept within **2–30 s**, or 5 s when it names none; then as a network error. The next address waits too: it is often on the same server. In the end the error says the server is busy |
| Another HTTP error | Retry once, then the next address |
| A connection the server drops (reset, or the response cut off) after the channel has played (K4) | Reconnected like a live stream that ended, and counted in the same limit: **6 in 10 minutes** per address in all. Before the channel has played it is a network error |
| A **live** stream that ends (R10): a live HLS window, or MPEG-TS with neither a length nor a duration | A transient interruption: reconnect the same address after 1, 2, then 4 s, at most **6 times in 10 minutes** per address. The 7th ending in that window moves to the next address; on the last one the "stream has ended" error shows |
| A stream with a known end (a file) that ends | Retry once, then the next address. Each address gets this one retry per tuning: playing again, even for a long time, doesn't restore it. If the retry ends too, on the last address, the error shows at once |
| A format the device can't play, or DRM | The next address at once, without a retry |
| Behind the live window (R4) | Back to the live edge, silently, at most **3 times in 60 s** per address. The 4th fall in that window moves to the next address; on the last one an "unstable connection" error shows, instead of looping |
| Short stalls (K3): rebuffering that recovers on its own, **3 in 60 s** | The next address of the same channel, if there is one and the attempt budget allows. Otherwise playback goes on and a warning says the connection is unstable and the channel has no backup. Stable playback for 30 s clears it. A reload's own buffering doesn't count |
| A frozen picture while playback goes on (K6): moving video shows **no new frame for 5 s** while the player plays | Reload the same address after 1, 2, then 4 s, at most **3 times in 10 minutes** per address, then the next address, then a "picture stopped" error |

- **Stall:** rebuffering for more than 15 s after the channel has played.
- **Start timeout:** a load that isn't playing after 30 s.
- **No loops:**
  - At most 10 reloads per recovery.
  - Recovery only moves forward through the channel's addresses. An address it has left
    is not loaded again until **Retry** or tuning the channel again, not even after long
    playback elsewhere or when backups are added meanwhile. When the last one runs out,
    the error shows.
  - A recovery ends after 30 s of uninterrupted playback. Then the attempt budget, and the
    retries of the address that is playing, are full again. The retry after an ended
    stream is the exception: only **Retry** or tuning the channel again restores it.
  - Without these rules, a file that plays to its end was loaded again up to 10 times
    before its error, and two addresses that each played over 30 s and then ended were
    loaded in turn forever.
- **Abandoned loads:** a load that recovery gives up, at a timeout or an error, is stopped.
  Nothing it reports afterwards counts, so a late answer can neither mark the next address
  as playing nor start sound and picture behind the error panel.
- **When everything fails:** the error panel says the channel can't be played and how many
  of its streams were tried. **Retry** starts again with a full budget. **Next channel**
  is a separate button and is never pressed for the user.
- **Changing channel** cancels any recovery in progress.
- **When the playing channel's own address changes**, the old one is dropped at once. This
  happens after a refresh, a sign-in to another Xtream account or with a new password, or
  when the user removes the backup that is playing. A channel that plays or recovers starts
  again on its new address. A channel showing its error keeps the error, and **Retry**
  plays the new address. The channel key alone never decides this, because Xtream keys are
  stream ids, the same in another account.

### Remembering what worked

- An address that plays is remembered for that channel key, in memory only, while the app
  process lives (up to 256 channels). The next time the channel plays, it starts there.
- The channel's own address is never replaced. The playlist cache, the lineup file and the
  last-channel setting keep it.

### How a frozen picture is detected (K6)

- **No polling.** The player's video-frame callback (`VideoFrameMetadataListener`) runs on
  the playback thread for every frame it is about to show. The engine counts them there and
  reports the count about once a second, with the id of the load the frames belong to.
  Reports of an earlier load are ignored. When frames stop, the reports stop, and a 5 s
  watchdog, re-armed by each report, fires.
- **Sound goes on, picture stopped.** The watchdog counts only while the player is ready and
  actually playing, so its clock (the audio clock, when there is sound) is running. That is
  the case it catches, and it has its own error and budget. When everything stops, the
  player is buffering instead, and the 15 s stall rule applies.
- **No false alarm on a still picture.** The watchdog arms only while the reports show
  moving video, at least 2 frames a second. A channel that shows a still image, or a new
  frame every few seconds, is never taken for frozen. Nor is a paused player, a buffering
  one, or one without a video surface.

### Provider connection limits (K4)

Many providers allow one stream connection per account at a time. The app keeps to that:

- One player, so at most one stream at a time, and no neighbouring channel is preloaded.
- A load that recovery or a channel change abandons is stopped before the next one starts.
- A refusal or a busy answer is waited out, as the table says, never asked again at once.
- Playlist downloads and streams share one connection pool, with their own timeouts
  (`HttpClients`, `docs/architecture.md` §4).

### What it can't detect

- **A picture that freezes right after its first frame**, before a second of moving video:
  it looks the same as a still-image channel.
- **Tunneled playback.** The frame callback isn't called in tunneled mode, so the check
  would never arm. The player doesn't use tunneling; if a measurement on the device turns it
  on, the check needs another signal.
- **A finite file without a length or duration** (a file sent in chunks) looks like a live
  stream to the player, so its end is reconnected like one (at most 6 times in 10 minutes),
  which restarts it.
- **Whether a linked entry really is the same channel.** That is the user's choice; the
  suggestion text says so.
- **Every way a provider signals its connection limit.** Only 401, 403, 429 and 503 are told
  apart. A provider that answers with another status, or just closes the connection, gets
  the generic handling. A `Retry-After` given as a date is ignored; the 5 s default applies.

None of these rules has been tested on the MITV-AXTU0: the frame callback's behaviour on its
decoder, the live-ending detection with real providers and the limits themselves need
measurement there.

### On screen

- **During recovery:** "Reconnecting to this channel" or "Trying backup stream 1 of 2 for
  this channel" appears over the video at once. Remote keys keep working.
- **Unstable connection** (K3, no backup left): a small notice at the top right while the
  channel goes on playing. It takes no focus.
- **Options → Backup streams:**
  - Linked backups: OK removes one.
  - Suggested entries: OK links one.
  - **Type an address**, then **Done**.

### Storage

- Linked backups are `B` lines in the source's lineup file, with the linked key or address
  percent-encoded. Older readers skip them.
- A typed address is stored as typed, like the playlist URL in settings. For an Xtream
  source, an address that contains the sign-in is refused.
- The encrypted Xtream account file also stores the second declared format. Files written
  before this change still read.

## 5. Sidebar layout

Since K10 (2026-12-09) the channel list is a single column; the categories moved to a panel
of their own.

- **Width.** A narrow sidebar on the left: 33 % of the screen's width, which is 317 of 960 dp,
  or 634 of 1920 px. The other 67 % is video alone.
  - Before K10 it took 44 %, with categories and channels side by side. Before that, 83 %.
- **Background.** The 85 % scrim, so the video shows through it. Over a white frame,
  secondary text keeps a 4.8:1 contrast.
- **Top.** The title, then a compact **category selector** that names the category shown
  and its channel count, with a ▾ arrow, and **Search** beside it.
- **Below.** The category's channels: the main content, filling the rest of the column.
  - A long name gets a second line before it ends with an ellipsis. The editor shows the
    full name.
  - Text stays at the tv-material sizes.
- **Category panel.** OK on the selector opens it beside the sidebar (half the width left
  beside it):
  - It holds **Refresh** and **Sources**, then every category with its count.
  - It opens on the category shown; Up from the first category reaches the two buttons.
  - Choosing a category closes it and focuses that category's first channel, or the
    selector when the category has none.
  - Back closes only the panel and returns focus to the selector.
- **Channel editor.** Options, number and backups open only from Menu or a held OK, as a
  separate panel beside the sidebar, 70 % of the width left beside it. It closes with Back.
  The category panel never opens over it.
- **Focus.** While a panel is open, only that panel can take focus.
- **D-pad.** Left from any channel, or Up from the first, reaches the selector; Right from it
  reaches Search. So Search is two presses away wherever the list is scrolled, and Back
  from search returns to the channel Left was pressed on.
- **Search and the on-screen keyboard.**
  - The column ends above an on-screen keyboard that gives its height, so the results
    stay visible. For that the activity is edge-to-edge and asks for `adjustResize`. The
    window, and with it the video surface, keeps its size: only the sidebar reads the
    keyboard's height from the insets.
  - **A keyboard that gives no height still covers the results.** The emulator's TV
    keyboard is one:
    - Its window fills the screen and is transparent. Its content insets are the whole
      height (`mGivenContentInsets=[0,1080][0,0]`), and the keyboard itself is drawn over
      the bottom 480 px.
    - The app's keyboard insets are therefore zero, so the app can't tell where the
      keyboard is.
    - In showcase shot `26-sidebar-search-keyboard` it covers the right end of the third
      and fourth results. The first two stay clear.
  - Whether the MITV-AXTU0's keyboard gives its height has not been checked. If it gives
    none, the results need another layout while it is open.
  - The keyboard's Search key closes it and focuses the first result.
- **Sizes.** All widths are shares of the screen (`ZumrosDimens.SIDEBAR_WIDTH_FRACTION`,
  `CATEGORY_PANEL_WIDTH_FRACTION`, `EDITOR_WIDTH_FRACTION`), not fixed sizes, so the
  layout keeps its proportions at 1280×720, 1920×1080 or 3840×2160. They are initial
  values, to be checked at viewing distance on the MITV-AXTU0.
- **Video.** It keeps playing while the sidebar and either panel are open.
- **Tests.**
  - Emulator, `ChannelManagementFocusTest`:
    - the width share (at most 35 %);
    - Left from any channel and Up from the first to the selector, Right to Search;
    - a 640×360 dp screen keeping the shares;
    - the panel beside the sidebar, holding focus, Up to Sources;
    - a chosen category focusing its first channel;
    - Back to the selector, an empty category on the selector;
    - a long name on two lines;
    - no channel row under a keyboard that gives a height of half the screen;
    - Back from search.
  - JVM, `MainViewModelLineupTest`: the panel's state.
  - Not tested: the MITV-AXTU0's own keyboard. The emulator's keyboard gives no height
    (above); showcase shot `26-sidebar-search-keyboard` shows it.

## 6. Remote controls

| Where | Key | Action |
|---|---|---|
| Channel list | Up / Down | Move through channels |
| | Left / Right | Between categories and channels |
| | OK | Play the channel |
| | Menu, or hold OK | Open the channel's options |
| | Up from the first channel | **Sources** (or the search field while searching) |
| | Back | Close options, then search, then the list |
| Categories | OK | Show **Search**, **All channels**, **Favorites**, a group, or **Hidden** (only when some are hidden) |
| Options panel | OK | Add or remove favorite · Hide or show · Move · Change number · Backup streams · Restore playlist order (only after renumbering) · Cancel |
| Backup streams | OK | Remove a linked backup · Link a suggested entry · Type an address · Done |
| | Back | From the address field, back to the backup list |
| Move mode | Up / Down | Move the channel one place |
| | OK or Back | Finish |
| Change number | OK on the field | Open the on-screen keyboard; enter 1–99 999, then **Save** |
| Source screen | OK | **Playlist URL** or **Xtream Codes** selector above the form |

- The options panel takes focus when it opens and keeps it until it closes.
- Back from search returns focus to the channel that had it before search opened, by
  channel key, also when the list was rebuilt meanwhile. If that channel has left the list,
  focus goes to its old place, or to the category when the list is empty.
- After an edit, focus returns to the edited channel. A channel that was hidden returns
  focus to its old place in the list.

Remote keys on full-screen video are unchanged (`TvScreen.handleRemoteKey`).

## 7. Tests

**JVM unit tests (`app/src/test`):**

| Area | Test file |
|---|---|
| `tvg-chno` parsing | `M3uParserTest` |
| Numbering, order and duplicate numbers | `LineupTest` |
| Favorites, hidden channels, categories, zapping order and wrap-around | `LineupTest` |
| Refresh merge | `LineupTest` |
| Lineup file format and corrupt files | `LineupStoreTest` |
| Debounced saves, and saves across a source change | `LineupStoreTest` |
| Search by name or number, ignoring case and accents | `ChannelSearchTest` |
| Xtream validation and URL building | `XtreamAccountTest` |
| Xtream sign-in and errors | `XtreamClientTest` |
| Streaming JSON and limits | `JsonReaderTest` |
| Encrypted account file: tampering, truncation, wrong key | `XtreamAccountStoreTest` |
| Per-source caches | `PlaylistRepositoryTest` |
| Source kind | `SettingsRepositoryTest` |
| Redacted `toString` | `PlayerControllerTest` |
| Recovery: retry, then the same channel's next address; exhaustion; retry limits; one retry per address for an ended stream; start and stall timeouts; session memory; channel id never changes | `StreamRecoveryTest`, `PlayerControllerTest` |
| Backup links: never automatic, suggestions, limits, survive refresh and edits | `StreamBackupTest`, `LineupStoreTest` |
| Xtream other declared format | `XtreamClientTest`, `XtreamAccountTest`, `XtreamAccountStoreTest`, `PlaylistRepositoryTest` |
| ViewModel flows | `MainViewModelLineupTest`, `MainViewModelXtreamTest`, `MainViewModelBackupTest` |

The ViewModel flows cover renumbering, moving, hiding, favorites, search, restore, restart,
refresh, sign-in and the encrypted-only password. For recovery, they cover failover to the
Xtream other format and to a linked entry. The tuned channel, its number, favorite flag and
the lineup order stay unchanged, and the saved last channel keeps its own address.

**Emulator tests (`app/src/androidTest`, API 34 TV emulator in CI):**
- `KeystoreAccountStoreTest`: the real Android Keystore.
- `TvFocusTest`: the existing D-pad tests, updated to the new list.
- `ChannelManagementFocusTest`:
  - Up from the first channel reaches Sources.
  - Menu opens options.
  - The options panel traps focus.
  - The release of the OK press that opened the options is ignored.
  - Move mode.
  - Focus in an empty category.
  - The reset confirmation starts on Cancel.
  - The source screen's initial focus for both forms.
  - The backup list: initial focus, OK links or removes, Backup streams in the options,
    the address field takes focus.
  - Back from search: focus returns to the channel focused before it, in a rebuilt list,
    or to its old place when that channel has gone.
  - The sidebar covers at most 45 % of the width; the editor opens beside it, not over
    it; Left and Right move between categories and channels.
- `TvFocusTest`, recovery: the indicator leaves keys on the video; a failed recovery keeps
  Retry focused.
- `TvFocusTest`, OK on video: an OK press or a held OK that opens the list activates
  nothing in it. Neither the row, Sources nor the options panel react to its
  repeats or its release.

## 8. Open items

- **Screenshots:** those in `docs/ui-showcase.md` predate the accounts. Since 2026-12-09 the
  UI showcase workflow signs in against a local Worker and captures the new flow; its
  artifact holds the current shots (`docs/testing.md` §4).
- **Several sources at once** (decision 5 in `CLAUDE.md`): an account can have several
  sources (the Sources screen switches between them); one plays at a time.
- **Not implemented for Xtream:**
  - EPG (`xmltv.php`).
  - Video on demand and series.
  - Catch-up.
  - Portal/MAC logins.
- **Stream recovery:**
  - The timings are code defaults, not yet measured on the device.
  - No settings screen changes them yet.
  - A frozen picture that the player reports as playing is not detected (section 4).
- **Number entry:** uses the on-screen keyboard. Typing digits on the remote depends on
  which keys the MITV-AXTU0's remote has, which isn't measured yet.
