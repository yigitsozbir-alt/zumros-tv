# Sources and channel management

ZUMROS TV is a player, not a provider. Users bring a source they are authorized to use.
The app bundles no channels and runs no backend that collects or distributes them.

**Status (2026-12-09):** implemented on the branch `feature/iptv-channel-management`.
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

## 4. Remote controls

| Where | Key | Action |
|---|---|---|
| Channel list | Up / Down | Move through channels |
| | Left / Right | Between categories and channels |
| | OK | Play the channel |
| | Menu, or hold OK | Open the channel's options |
| | Up from the first channel | **Change playlist** (or the search field while searching) |
| | Back | Close options, then search, then the list |
| Categories | OK | Show **Search**, **All channels**, **Favorites**, a group, or **Hidden** (only when some are hidden) |
| Options panel | OK | Add or remove favorite · Hide or show · Move · Change number · Restore playlist order (only after renumbering) · Cancel |
| Move mode | Up / Down | Move the channel one place |
| | OK or Back | Finish |
| Change number | OK on the field | Open the on-screen keyboard; enter 1–99 999, then **Save** |
| Source screen | OK | **Playlist URL** or **Xtream Codes** selector above the form |

- The options panel takes focus when it opens and keeps it until it closes.
- After an edit, focus returns to the edited channel. A channel that was hidden returns
  focus to its old place in the list.

Remote keys on full-screen video are unchanged (`TvScreen.handleRemoteKey`).

## 5. Tests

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
| ViewModel flows | `MainViewModelLineupTest`, `MainViewModelXtreamTest` |

The ViewModel flows cover renumbering, moving, hiding, favorites, search, restore, restart,
refresh, sign-in and the encrypted-only password.

**Emulator tests (`app/src/androidTest`, API 34 TV emulator in CI):**
- `KeystoreAccountStoreTest`: the real Android Keystore.
- `TvFocusTest`: the existing D-pad tests, updated to the new list.
- `ChannelManagementFocusTest`:
  - Up from the first channel reaches Change playlist.
  - Menu opens options.
  - The options panel traps focus.
  - The release of the OK press that opened the options is ignored.
  - Move mode.
  - Focus in an empty category.
  - The reset confirmation starts on Cancel.
  - The source screen's initial focus for both forms.

## 6. Open items

- **OK on video:** an OK press on full-screen video can activate a control in the list it
  opens (`docs/ui-showcase.md`, shot x1). A separate fix is pending. This work leaves
  `TvScreen.handleRemoteKey` alone. The options panel ignores only the stray release of
  the press that opened it.
- **Screenshots:** those in `docs/ui-showcase.md` show the list and the import screen before
  this work. `tools/showcase/capture.sh` still finds its key paths, but its shots should be
  retaken.
- **Several sources at once** (decision 5 in `CLAUDE.md`): still one active source.
- **Not implemented for Xtream:**
  - EPG (`xmltv.php`).
  - Video on demand and series.
  - Catch-up.
  - Portal/MAC logins.
- **Number entry:** uses the on-screen keyboard. Typing digits on the remote depends on
  which keys the MITV-AXTU0's remote has, which isn't measured yet.
