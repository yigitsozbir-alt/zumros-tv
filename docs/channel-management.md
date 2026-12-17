# Sources and channel management

ZUMROS TV is a player, not a provider. Users bring a source they are authorized to use.
The app bundles no channels and runs no backend that collects or distributes them.

**Status (2026-12-09):** implemented on the branch `feature/iptv-channel-management`,
including same-channel stream recovery (section 4).

**Interface (2026-12-11):** the channel list, a channel's actions and search were rebuilt from
the owner's design reference as a floating panel, a dialog and a search panel (section 5 and
`docs/design.md`). The lineup, the recovery and the stored data described here did not change.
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

### Channels a broadcaster signs (`zumros-token-url`)

Added on 2026-12-16 (branch `feat/atv-official-live-shortcut`, PR #8) at the owner's request,
for ATV, which the owner states has allowed it. The app cannot check that permission.
**Not tested on the device, and not tried against the broadcaster's real services** (see
"What is not known" below).

Some broadcasters' web players play no fixed address. The player page first asks two
services of the broadcaster:
1. A **metadata service**, which names the channel's unsigned HLS address (`VideoUrl`, and
   `VideoMobileUrl` for phones) and whether the viewer's region may watch (`IsGeoBlocked`).
2. A **token service**, asked with that address as `url=`, which answers it signed for a
   limited time (`Url`, with `e`, `st` and more in its query).

**Declaring one.** The administrator puts the channel in a playlist of his own and adds that
playlist as a source in the panel. The entry names the token service in an attribute, the
player page as its referrer, and the metadata service as its address:

```
#EXTINF:-1 tvg-id="…" group-title="…" zumros-token-url="https://token.example.com/secure?123456",Name
#EXTVLCOPT:http-referrer=https://www.example.com/live
https://player.example.com/getvideo/<video id>/<website id>
```

No real address of such a service is in the code or the repository. An entry with the
attribute needs an https token service and an https address of its own; otherwise it is
skipped and counted with the playlist's skipped entries.

**What the app does** (`WebPlayerSigner`, `PlayerController`):
- As each load of the channel starts, the player asks the two services and plays the signed
  address as HLS. The start timeout (30 s) covers the signing; each service call has a 12 s
  deadline (`HttpClients.signing`).
- `VideoUrl` comes first; `VideoMobileUrl` only when `VideoUrl` is missing or is not an
  https HLS address. The token service gets the address exactly as the metadata service
  wrote it, percent-encoded by OkHttp, after the token service's own query (`?123456&url=…`).
  The 1080p or other variant is never built or pinned: Media3 picks it from what the
  signed address serves.
- Every request: https only, and a redirect that leaves https is refused. Answers are read
  with the streaming JSON reader, up to 256 KiB. Headers: `Accept: application/json`, the
  entry's user agent or else the one the streams are fetched with, the entry's referrer and
  the origin derived from it.
- The signed address is remembered **in memory only**, until 5 minutes before the expiry it
  carries (`e`, Unix seconds); without `e`, or with one more than 2 days away, for 60 s at
  most. It is never saved, synced, reported or logged: the request, the saved last channel
  and the lineup keep the entry's own address and its token service.
- Leaving the channel cancels its signing, and an answer that still arrives is dropped. The
  stream before it stops while the new one is signed.
- A refreshed playlist with the same entry does not sign again or restart the channel.
- A retry within the channel's recovery (section 4) reuses the remembered signature while it
  is valid, and asks the services again once it is not.

**Renewal.** When the stream refuses a signed address (HTTP 401, 403, 404 or 410):
- A signature that was reused, or that has already played, has probably expired. It is
  forgotten and the channel is signed anew at once, at most 3 times in 10 minutes
  (`RecoveryPolicy.signingRenewals`); beyond that the channel fails (`sign.stream.renewals`).
- A signature asked for just now and refused before it played is the broadcaster's answer.
  The channel fails at once, without asking again (`sign.stream.http.<status>`).

**Errors.** Each failure shows one of the playback errors and is reported to the server with
a diagnostic code, never an address (`<stage>` is `metadata` or `token`):

| Failure | Shown as | Retry | Code |
|---|---|---|---|
| No connection, or no answer in time | No connection | With the usual waits | `sign.<stage>.network`, `.timeout` |
| HTTP 401 or 403 from a service | Not authorized | Once, after 5 s | `sign.<stage>.http.403` |
| HTTP 404 or 410 from a service | Channel unavailable | Never | `sign.<stage>.http.404` |
| HTTP 429 or 5xx | Server busy | After at least 5 s | `sign.<stage>.http.503` |
| `IsGeoBlocked` true | Region blocked | Never | `sign.metadata.region_blocked` |
| `success` false | Channel unavailable | Once | `sign.metadata.not_successful` |
| `Success` false | Not authorized | Once, after 5 s | `sign.token.not_successful` |
| No https HLS address in the answer | Unexpected answer | Once | `sign.metadata.no_stream_address`, `sign.token.invalid_signed_address` |
| Not JSON, or over 256 KiB | Unexpected answer | Once | `sign.<stage>.invalid_json`, `.too_large` |
| A service address that is not https, or a redirect off https | Unexpected answer | Never | `sign.<stage>.insecure` |
| The stream refuses a fresh signature | Not authorized (Channel unavailable for 404) | Never | `sign.stream.http.403` |

The Turkish texts: "Yayıncının servisi bu yayın için oynatma izni vermedi." (not authorized),
"Yayıncı bu yayını bulunduğun bölgede sunmuyor." (region blocked) and "Yayıncının
servisinden beklenmeyen bir yanıt geldi." (unexpected answer).

**What it never does:** forge, extend or reuse a signature beyond its expiry, change the
region the services see, remove DRM, or play an address the services refused. Nothing
switches to another channel.

**What is not known** until the channel plays on the device, because the build machine
cannot reach the broadcaster's services (they are not on its network allowlist):
- Whether the services still answer as captured on 2026-12-14, and whether they answer an
  app the way they answer the web player. The services get the same referrer and origin;
  no cookie is sent. The stream requests send the referrer and no origin.
- Whether the device's region may watch; the metadata service says so (`IsGeoBlocked`).
- Whether the signature is bound to the viewer's IP address or user agent. The app signs and
  plays from the same device, with the same user agent, so either should hold.
- Whether the CDN writes the signature into the addresses inside its playlists. Media3, like
  a browser, drops the base address's query when it resolves a relative address; if the CDN
  expects the signature on every request without writing it in, playback fails with
  `sign.stream.http.403`, and the player would have to carry the query itself.
- How long a signature lasts. The captured one was valid about 12 hours.

### Switching and refreshing

- Signing in to Xtream, or importing a playlist URL, replaces the active source.
  Leaving Xtream (importing a URL, or the debug test channels) deletes the stored Xtream
  sign-in.
- Only the active source's playlist cache is kept. Lineup files are kept per source, so an
  earlier source's arrangement returns when it is loaded again.
- **Kanal listesini yenile** in Settings → Uygulama reloads a URL or Xtream source. The
  built-in test channels have nothing to refresh, so they have no such row.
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
  of its streams were tried. **Tekrar dene** (Retry below) starts again with a full budget.
  Its other button, **Kanal listesi**, opens the channel panel, and Up and Down still change
  channel. Nothing changes channel for the user.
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

## 5. The channel panel

Since 2026-12-11 the channels are in a **floating panel** at the left of the screen, built
from the owner's design reference. It replaces the K10 sidebar (a single column, 33 % of the
width, with the categories and a channel's editor in panels beside it). Its measures, colours
and every state are in `docs/design.md` §3.3–§3.6; this section says how the lineup uses it.

- **Size.** 322 of 960 dp, inset from the screen's edges, with the picture visible around
  it. It shows five whole channel rows.
- **Top.** A **category selector** that names the category shown and its channel count,
  then two icons: **Ara** (search) and **Ayarlar** (settings).
- **Rows.** A channel's number, a tile with its first letter, its name and its marks: the
  playing channel, a favorite, a hidden channel, a channel being moved.
  - The focused row stays in the same place while the list moves under it, and no row is
    ever cut by the panel's edge (`RowSlots`).
- **Categories.** Left from a channel, or OK on the selector, shows the categories in the
  same panel, each with its count, opened on the one shown.
  - Choosing one shows its channels, focused on the playing channel when it is among them,
    otherwise on the first; an empty category focuses the selector and says what to do.
  - Right or Back returns to the channel that had focus.
  - Search and Settings stay above the categories too.
- **A channel's actions.** Holding OK on a channel, or Menu, opens a dialog in the middle
  of the dimmed picture: favorite, hide, move, number, backup streams, information, the way
  back to the playlist's own order (only after renumbering) and Vazgeç.
  - It takes focus when it opens and keeps it until it closes; Back closes it, and focus
    returns to its channel, or to that channel's place when it was hidden.
  - **Numara** is typed on the dialog's own number pad; a remote's digit keys type too.
  - **Taşı** returns to the panel with the channel marked: Up and Down move it one place,
    OK or Back ends the move.
  - **Kanal bilgisi** shows the channel's number, name and category, whether it is a
    favorite or hidden, its backup streams, its guide id and whether it is copy-protected.
    It never shows an address.
- **Search.** A floating panel across the screen with its own Turkish keys beside the
  results, so no system keyboard covers them; a keyboard that is plugged in types too.
  - Search matches a name or a number, ignoring case and accents (`ChannelSearch`).
  - Back returns focus to the channel that had it before search opened, by channel key, also
    when the list was rebuilt meanwhile. If that channel has left the list, focus goes to
    its old place, or to the selector when the list is empty.
  - On a touch layout search is a text field with the system keyboard.
- **The system keyboard** is still used for one thing on the TV: typing a backup stream's
  address. The field stays above a keyboard that gives its height. The emulator's TV
  keyboard gives none; whether the MITV-AXTU0's does has not been checked.
- **Video.** It keeps playing while the panel, the categories, search and a dialog are open.
- **Tests.**
  - Emulator, `ChannelPanelFocusTest` (23): the panel's focus on the playing channel, whole
    rows and the fixed focused row, the header, the categories and their edges, search on
    its own keys, Back from search, an empty category, the favorites.
  - Emulator, `ChannelManagementFocusTest` (21): the dialog from Menu and from a held OK,
    its focus trap and edges, every action, the number pad and digit keys, the backups, the
    information, moving a channel.
  - JVM, `MainViewModelLineupTest`: the panel's state.
  - Not tested: any of it on the MITV-AXTU0 or with its remote.

## 6. Remote controls

| Where | Key | Action |
|---|---|---|
| Channel panel | Up / Down | Move through channels |
| | OK | Play the channel and close the panel |
| | Hold OK, or Menu | Open the channel's actions |
| | Left | The categories |
| | Up from the first channel | The category selector; Right from it, **Ara** and **Ayarlar** |
| | Back | Close the dialog, then search or the categories, then the panel |
| Categories | Up / Down, OK | Choose **Tüm kanallar**, **Favoriler**, a group, or **Gizli** (only when some are hidden) |
| | Right, Back | Back to the channels |
| A channel's dialog | OK | Add or remove favorite · Hide or show · Move · Change number · Backup streams · Information · Restore playlist order (only after renumbering) · Cancel |
| Backup streams | OK | Remove a linked backup · Link a suggested entry · Type an address · Done |
| | Back | From the address field, back to the backup list |
| Move mode | Up / Down | Move the channel one place |
| | OK or Back | Finish |
| Change number | The dialog's number pad, or digit keys | Enter 1–99 999, then **Kaydet** |
| Search | The panel's keys | Type; Left reaches the results, OK plays one |

- The dialog takes focus when it opens and keeps it until it closes.
- After an edit, focus returns to the edited channel. A channel that was hidden returns
  focus to its old place in the list.
- The OK press that opened the panel or a dialog activates nothing in it: its repeats and
  its release are consumed (`TvScreen.handleRemoteKey`).

Remote keys on full-screen video are in `docs/design.md` §4.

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
| Signed channels: the services, their limits and the remembered signature | `WebPlayerSignerTest` |
| Signed channels in the player: stale answers, renewal and its limit, every failure's error and code | `SignedPlaybackTest` |
| `zumros-token-url` parsing | `M3uParserTest` |
| ViewModel flows | `MainViewModelLineupTest`, `MainViewModelXtreamTest`, `MainViewModelBackupTest`, `MainViewModelSignedChannelTest` |

The ViewModel flows cover renumbering, moving, hiding, favorites, search, restore, restart,
refresh, sign-in and the encrypted-only password. For recovery, they cover failover to the
Xtream other format and to a linked entry. The tuned channel, its number, favorite flag and
the lineup order stay unchanged, and the saved last channel keeps its own address.

**Emulator tests (`app/src/androidTest`, API 34 TV emulator in CI):**
- `KeystoreAccountStoreTest`: the real Android Keystore.
- `SignedHlsPlaybackTest` (3): a signed address through the real Media3 player, from a local
  stand-in for a CDN that refuses every unsigned request: it plays, an expired signature is
  renewed, and a refused fresh one fails as refused.
- `TvFocusTest` (21): the keys on full-screen video, the banner, the logo and the clock, the
  error panel, the buffering and recovery cards, the welcome.
  - Recovery: the indicator leaves keys on the video; a failed recovery keeps Retry focused.
  - OK on video: an OK press or a held OK that opens the panel activates nothing in it.
- `ChannelPanelFocusTest` (24) and `ChannelManagementFocusTest` (22): section 5.
- `FocusVisualTest` (8): the focus border as drawn, read from the screen (`docs/design.md` §2).
- `SettingsFocusTest` (15), `AccountScreensFocusTest` (20), `PhoneLayoutTest` (18),
  `BrandSplashTest` (2), `LaunchEntryTest` (5): `docs/testing.md`.

## 8. Open items

- **Screenshots:** `docs/ui-showcase.md` holds the shots of one run of the UI showcase
  workflow, which signs in against a local Worker; the artifact of the newest run holds the
  current ones (`docs/testing.md` §4).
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
- **Signed channels** (section 1): the real services and the real CDN have never been asked
  from here; the device checks are in `docs/testing.md` §8. The timeouts (12 s per service
  call) and the renewal limit (3 in 10 minutes) are starting values, to be measured there.
- **Number entry:** uses the dialog's own number pad (since 2026-12-11). Digit keys type
  too, on a remote that has them; which keys the MITV-AXTU0's remote has isn't measured yet.
