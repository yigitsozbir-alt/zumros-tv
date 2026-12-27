# ZUMROS TV interface design

Status on 2026-12-11: the whole interface was rebuilt from the owner's design reference of
that day. Playback, recovery, the lineup and the stored data are as before; every screen is
drawn anew over the same state and actions. **Not tested on the Mi Stick or on a phone.**
Emulator screenshots of every screen are in `docs/ui-showcase.md`.

The brand itself (the logo, the launch intro, pairing and sign-in as flows) is in
`docs/brand.md`. This file is the interface: its system, its screens and its keys.

## 1. Where it comes from

The owner's reference pack (2026-12-11) holds twelve TV screens, a design-system overview, a
D-pad diagram and a brief. Its approved decisions:

- **A+C: cinematic premium and luxury minimal.** The picture is the product; what the app
  draws over it is little, quiet and exact.
- A **floating channel panel**, at medium density, in place of the sidebar.
- A **bottom banner** for the channel's information.
- Deep plum `#170F19`, rose gold `#E9B1A8`, blush `#F6CDD0`, white, muted text `#C8B9C2`.
- Manrope, in 400, 500, 600 and 700.

The pack's images are guidance, not assets: none of them is in the app. Every screen is
built from Compose components, and the reference's channel names and programme titles are
placeholders that appear nowhere in the code, the tests or these docs.

## 2. The system

Everything here lives in `ui/theme` (`Tokens.kt`, `Theme.kt`). Screens use these tokens and
the components of `ui/components` only: no raw colour, size or text style anywhere else.

### Colours

| Token | Value | Use |
|---|---|---|
| `Background` | `#170F19` | The plum base of every full screen |
| `Surface` | `#211825` | Opaque panels on the base: the sign-in card |
| `SurfaceRaised` | `#2E2233` | Controls at rest: buttons, keys, fields, a dialog's and the settings' rows |
| `SurfaceFocused` | `#39273B` | A focused row or control, under its border |
| `Card` | `#251A28` | A channel or category row at rest in a floating panel |
| `Tile` | `#402E43` | The tile behind a channel's letter, later its logo |
| `Panel` | `#170F19` at 96 % | Panels that float over live video: the channel panel, search, the banner |
| `Dialog` | `#1D1320` | Dialogs and the error panel, over the dimmed picture |
| `Dim` | black at 60 % | The picture behind a dialog or an error; the shade behind the top bar |
| `TextPrimary` | `#FFFFFF` | Names, titles, values |
| `TextSecondary` | `#C8B9C2` | Second lines, hints, labels of facts |
| `Accent` | `#E9B1A8` | Focus, the playing channel, the chosen category, the primary action |
| `AccentSoft` | `#F6CDD0` | The logo's second tone, a tile's letter, the pairing code |
| `OnAccent` | `#170F19` | Text on `Accent` |
| `Error` | `#FF6B6B` | Error text and marks |
| `Outline` | `Accent` at 45 % | The thin outline of a button at rest |

Contrast on `Background`: primary text 18.8:1, secondary 10.0:1, rose gold 10.1:1, blush
13.0:1, error 6.8:1. On `SurfaceFocused`, the lightest surface, secondary text keeps 7.3:1.
`Panel` over a white frame is still `#201822`, where secondary text keeps 9:1.

### Type

`ZumrosType`, all Manrope. Nothing is smaller than 12 sp.

| Style | Size / line | Weight | Use |
|---|---|---|---|
| `Display` | 28 / 36 sp | Bold | A screen's headline, the clock |
| `Title` | 22 / 28 | Bold | A panel's or dialog's title, the banner's channel name |
| `Heading` | 17 / 22 | SemiBold | A button, a typed field, a tile's letter |
| `Menu` | 17 / 22 | Medium | A channel's name in a row, a category, a settings section |
| `Body` | 15 / 22 | Regular | Running text and values |
| `Label` | 15 / 20 | Medium | Channel numbers, a setting's name and value, keys |
| `Caption` | 12 / 16 | Regular | A row's second line, counts, hints, the date |
| `Numeral` | 27 / 32 | Bold | The banner's channel number |
| `Code` | 40 / 48 | Medium, spaced | The pairing code |

### Shapes and measures

- Corners: 16 dp for panels, dialogs and the banner; 10 dp for rows, buttons, keys and
  fields; 8 dp for a channel's tile.
- A floating panel stands 36 dp from the sides and 32 dp from the top and bottom, with 12 dp
  of padding: its edge may sit outside the 48 × 27 dp safe margin, and what it holds is back
  on it (36 + 12 = 48).
- The canvas is 960 × 540 dp (1920 × 1080 px at the usual TV density).

### Focus

Focus looks the same everywhere (`FocusCard`): a **2 dp rose-gold border, a lighter fill and
a scale of 1.02**. The playing channel has its own marker, a rose-gold bar and number, so
focus and "playing" never look alike. A chosen category or settings section keeps its name in
rose gold. On a touch screen focus is drawn only once a key has moved it (`focusShown`).

Every row, key, button, tab and checkbox is a `FocusCard`, and `FocusCard` learns of focus
from the focus system itself (`onFocusChanged`). tv-material draws focus from an interaction
source that it starts to follow a moment after an element is composed, so an element that
was given focus as it appeared was focused but drawn at rest: the only action of a dialog's
step, or the row that takes over when the focused one goes. `FocusVisualTest` reads the
border from the screen's pixels, for each kind of element.

### Motion

A floating panel or dialog arrives in 220 ms with a fade and a 16 dp slide, and leaves at
once, so a press never waits (`Modifier.enterFrom`). The banner and the top bar arrive in
180 ms over 8 dp. Both are read in the draw phase only: an arrival recomposes nothing.
Nothing loops and nothing crossfades between channels. The owner's reference asked for
these two entrances; the launch intro is the other exception (`docs/brand.md` §4).

## 3. The screens

### 3.1 Player

While a channel plays, the screen is the picture and nothing else. Buffering shows a small
card in the middle after half a second; recovery shows one at once, naming the backup being
tried.

### 3.2 Banner and top bar

A change of channel, or Left, Right or Info, brings both; they leave together after the time
chosen in Settings (3, 5, 8 or 12 s; 5 by default). Neither takes focus.

- **Banner** (`InfoBanner`): 96 dp high across the bottom. The channel's number in rose
  gold, its tile, its name, then a second column: the category, and one line about the
  stream (opening, "Yedek yayın 1 / 2", or the hint for the remote).
- **Top bar** (`PlayerTopBar`): the small logo at the left, the clock and the date at the
  right, on a shade that fades down from the top edge. The viewer can keep it on screen
  (Settings → Görüntü → Logo ve saat → Her zaman).
- **The clock shows Turkey's time** (`Europe/Istanbul`), whatever zone the device is set to
  (owner, 2026-12-11). It reads the device's clock, wakes once a minute, and only while shown.

### 3.3 Channel panel

OK opens it (`ChannelBrowser`): 322 dp wide, a third of the screen, floating at the left
with the picture playing all around it.

- **Header.** The category shown, with its number of channels, is itself the control that
  opens the categories. Search and Settings are two icons beside it.
- **Rows.** 64 dp high: number, tile, name and, under it, the category. Five are in view.
  The panel opens on the playing channel.
- **OK** plays the focused channel; the panel closes and the banner shows.
- **Holding OK** (or Menu) opens the channel's actions (§3.5).
- **Left** opens the categories (§3.4). **Up** from the first row reaches the header.
- A line at the bottom says so: "OK'a basılı tut: seçenekler · Sol: kategoriler".
- A favourite carries a rose-gold star; a hidden channel, shown only in the Gizli category,
  says "Gizli".

### 3.4 Categories

They take the channels' place in the same panel: Tüm kanallar, Favoriler, the source's own
groups and, when something is hidden, Gizli, each with its number of channels. The list
opens on the category shown. OK chooses one and focus goes to the playing channel if the
category holds it, else to its first channel. Right or Back returns to the channels with
nothing changed. Search and Settings stay above them, so both are a few presses from any
channel however long the list is.

### 3.5 A channel's actions

A dialog over the dimmed picture (`ChannelDialog`), 440 dp wide, titled with the channel's
number and name:

1. Favorilere ekle / Favorilerden çıkar
2. Kanalı gizle / Kanalı göster
3. Taşı: the panel returns with the channel lifted; Up and Down move it, OK ends the move.
4. Numarayı değiştir: typed on the dialog's own number keys, or on a remote's digits.
5. Yedek yayınlar: linked backups, suggestions to confirm, and a typed address.
6. Kanal bilgisi: what the app knows about the channel. Never its address.
7. Listenin kendi sırasına dön, only when the order or numbers were changed; it asks first.
8. Vazgeç

The OK that opened the dialog cannot click its first action: the dialog ignores a release
whose press began outside it.

### 3.6 Search

Search takes the panel's place across the screen (`SearchPanel`). On a TV the query is typed
on the panel's own keys: the Turkish alphabet in its order, then Q W X and the digits, then
Boşluk, Sil and Temizle. The results stand beside the keys, so no system keyboard ever
covers them and the remote never leaves the panel. A keyboard, where there is one, types
too. OK on a result plays it; holding OK opens its actions; Back returns to the channel that
had focus before the search. A touch screen keeps a text field and the system keyboard.

### 3.7 A channel that cannot open

The picture dims and a panel says "Bu kanal şu anda açılamadı", with the reason below it and,
when more than one was tried, how many of the channel's streams were. **Tekrar dene** has focus; **Kanal listesi**
is beside it. Up and Down still change channel behind the panel. The app never moves to
another channel by itself.

### 3.8 Settings

A full screen (`SettingsScreen`), reached from the channel panel's Settings icon. The
sections are a menu at the left; the one in focus is the one shown. OK or Right goes into
its rows, Left comes back, Back returns to the channel panel. It holds only what works:

| Section | Rows |
|---|---|
| Görüntü | Görüntü oranı (Sığdır, Doldur, Uzat) · Bilgi bandı süresi · Logo ve saat |
| Oynatma | Arabellek (Düşük gecikme, Dengeli, Kararlı): the playing channel reconnects with it |
| Uygulama | Kaynaklar ve hesap · Kanal listesini yenile · Sürüm |
| Cihaz | Model, Android, memory, display, density, and the video decoders of the device |
| Tanılama | Connection, server, source, channel count, last refresh, playback state |

OK on a setting moves it to its next value, and a line under it says what that value does.
The choices are kept on the device (`ViewerPrefs`); signing out keeps them. **Cihaz** shows,
on the TV itself, the facts CLAUDE.md asks to be measured there. **Tanılama** names the
server by host only and a stream by its place among the channel's addresses, never by
address.

### 3.9 Sources and account

Settings → Uygulama → Kaynaklar ve hesap (`SourcesScreen`): the account, its sources (OK
plays one), Tekrar kontrol et, Başka bir cihazda giriş yap (a one-time code) and Çıkış yap,
which asks first and starts on Vazgeç. Back returns to the row that opened it. With no
source yet it is the first screen after sign-in, as the empty state.

### 3.10 Sign-in, pairing and no connection

They share one page (`BrandPage`): the logo above, the matter in the middle, the legal note
below. Their flows are in `docs/brand.md` §2 and §3.

### 3.11 The mandatory update

Release builds only, when a newer release is published (`docs/release.md` §8). The screen
covers everything (`UpdateGate`, `ui/update/UpdateScreen.kt`) and is a `BrandPage` like
sign-in: the logo above, and below it the footer "Güncelleme kanallarını, sıralamanı ve
ayarlarını silmez.". In the middle, from the top:

- **What is happening:** the title (Display) and what comes next (Body, `textSecondary`).
  TalkBack reads them politely as they change.
- **The download:** the percent (Title), the megabytes received (Label) and a 440 dp bar
  (`ProgressBar`: an `accent` fill on a `surfaceRaised` track, with no animation). Without a
  known size, only the megabytes.
- **One large primary button,** at least 320 × 64 dp with Title text, focused as the screen
  appears. It reads GÜNCELLE, then the step it waits for, with the button's own progress
  beside it (İndiriliyor, Doğrulanıyor, İzin bekleniyor, Kurulum açık), and TEKRAR DENE after
  a failure, which first reads Denetleniyor while the release is asked again. It keeps its
  place and focus through every step.
- **A failure** replaces the text with a panel marked in `error` at its side, as the sign-in
  form's error does. It says what went wrong and what is kept, and stays until the viewer acts
  or a release that was withdrawn lets the app go. Sürüm bilgisi alınamadı is the failure to
  ask the release again.
- **"Şimdilik devam et"** stands beside the button where the device cannot install, and once
  the same update failed a second time in the session, but never after a package that failed
  its checks. In the second case a note under the error panel (Body, `textSecondary`) says that
  going on installs nothing and that the update is asked for again in 6 hours or when the app
  opens anew (`docs/release.md` §8). The large button keeps focus; Right reaches this one.
- **The versions,** under the buttons: "Yüklü sürüm … · Yeni sürüm …" (Caption).

Focus stays on the update's buttons. The app behind keeps its place but gets no focus and no
key, and TalkBack does not read it. When the update lets it go, focus returns where it was.
The page is opaque, and nothing plays behind it: the player is released while the update is
in front (`MainViewModel.holdPlayback`). Back leaves the app for the home screen.

### 3.12 Watch Party

The owner's design of 2026-12-25: amber `#E9B765` and champagne `#F3DDB3` on anthracite
`#101012` (`WatchPalette`), only here and in the player while the TV is in a room; everything
else stays rose gold and plum. `ui/watch`, and the same colours on the web pages.

- **Home** at the left over the picture: the room or a new one, invitations, friends, the friend
  code, and Yenile beside the title. Down from the rooms reaches whoever waits for an answer
  first. An invitation, a request, a new room and the code are dialogs over it.
- **The room** is a panel of 336 dp at the right: who is here (eight seats), the chat, eight
  reactions sent with one press, and a message said, chosen from ready phrases or typed. What
  was typed waits there until it is sent, the room is left, or a message heard is taken to the
  keys in its place. While the chat has focus, long
  messages are whole and a new one does not take away the older ones being read. Only the owner
  is offered to invite, as the server allows.
- **Sesle yaz** (the owner's request of 2026-12-27: whoever watches on the TV speaks rather than
  types) stands first in the room and beside the keyboard. The words appear as they are said,
  large enough for the sofa; the channel plays on without its sound meanwhile. Nothing is sent
  before the viewer has seen it: the message heard shows whole, in smaller letters the longer it
  is, and waits, also while the app is away, for Gönder, Yeniden söyle or Klavyeyle düzelt. These
  come up by themselves, so an OK that was meant for Bitti presses none of them. The first press asks
  for the microphone; Bitti or silence ends the message, a minute at most. A failure says what to do,
  with the speech service's own error number, and Yeniden dene asks the TV's other speech service
  first, where it has one. A service that says it is busy or gone, as while Android still closes
  the message before, is asked again, three times within four seconds. A TV without a speech
  service shows none of it.
- **The channel follows** a member's change 3 seconds after its first picture; Back until then
  keeps it to this TV, and up to 2 seconds later does nothing, so that a late press never leaves
  the app. Until that picture the panel and the banner say Kanal açılıyor…, and another's change
  does not take the viewer away. A channel this list does not have is said so, and nothing else
  plays instead. A TV that is not on the room's channel though nobody wished it (its stream gave
  up, the source changed, the room did not get the change) says so, offers the way back, and
  goes on following and leading the room.
- **Over the picture** with the panel closed: one short notice at a time and at most three
  rising reactions, at the lower right. They take no focus.
- **An invitation or a friend's request** shows by itself the moment it is made (the owner's
  request of 2026-12-27), once and for 8 seconds. While a room, a page or another screen of the
  app is in front it waits its turn; what Home has shown is not said again. On Home a new
  invitation takes the focus only until the viewer has pressed a key there, and after Yenile.

Left out on the TV: typing a friend's code, removing a member, renaming a room (the web page
has them). The app on a phone shows nothing of it; phones use the web page.

## 4. The remote

| Where | Key | What it does |
|---|---|---|
| Picture | Up / Down, CH+ / CH− | Next / previous channel; the banner follows each press |
| | OK, Menu | The channel panel |
| | Left, Right, Info | The banner and the top bar |
| | Right again, with the banner up | Watch Party; in a room the first Right opens it |
| | Back | Leaves the app; in a room, until 3 seconds after a new channel's first picture, keeps that channel to this TV |
| Watch Party | Back | One step at a time: the keyboard, the ready phrases, the room, the picture; from Sesle yaz, back to the keyboard it was opened from, else to the room |
| Sesle yaz | OK | Bitti; then Gönder. A row that has just come up takes no press for 0.7 seconds, and never one that began before it |
| Channel panel | Up / Down | Through the channels |
| | OK | Plays the channel |
| | OK held, Menu | The channel's actions |
| | Left | The categories |
| | Back | Back to the picture; with nothing playing, it leaves the app |
| Categories | OK | Chooses the category |
| | Right, Back | Back to the channels |
| Dialog | OK | The focused action |
| | Back | Closes it; from a typed address, back to the backups |
| Moving a channel | Up / Down | Moves it one place |
| | OK, Back | Ends the move |
| Search | The panel's keys, OK | Types; OK on a result plays it |
| | Back | Back to the channels |
| Error panel | OK | The focused action |
| | Up / Down | Next / previous channel |
| Settings | Up / Down | Through the sections, or the rows |
| | OK, Right / Left | Into the rows / back to the sections |
| | Back | Back to the channel panel |

This is the reference's D-pad diagram: Up and Down walk the list, Left and Right pass between
the panel and the categories, OK opens and chooses, Back closes the open layer, a long OK
opens a channel's actions, and Menu does the same on a remote that has it.

A press that opens a panel is consumed whole: its repeats and its release never reach what
the panel focuses (`TvScreen.handleRemoteKey`).

## 5. Lists under the remote

Lists of equal rows keep the focused row in a fixed place and move under it (`RowSlots`,
`SlottedRows`): two rows stay above the focused channel, three above the focused category.
The list's height ends exactly under a whole row, so no row ever stops half-way at an edge.
Without this, a TV scrolls the focused row to 30 % of the list's height, wherever that falls
between two rows. A touch screen keeps the platform's own scrolling.

This changes how every list on the TV moves, and it has been seen only on an emulator and
in local renders. It is the first thing to look at on the Mi Stick.

## 6. Phones

The same components, laid out for touch (`ScreenLayout`):

- **Upright**: the picture on top at 16:9, the banner and a Kanallar button below it; the
  channel list, a dialog or search fill that space instead of floating.
- **Sideways**: as on the TV, with the phone's own margins.
- A tap on the picture opens the list; a swipe up or down on it changes channel. A tap
  plays a channel; touching and holding opens its actions. Moving a channel has buttons.
- Upright, Settings puts its sections in a row of tabs.
- Since 2026-12-11 the app has a launcher icon on phones (CLAUDE.md, Decisions).

## 7. What the reference shows and the app does not

Left out on purpose, each for a reason the owner already set:

- **Programme titles, times and progress** in the banner, the rows and the dialog: the app
  has no guide data until EPG is built (Milestone 4). Nothing is invented in its place: the
  banner's second column shows the category and the stream's state.
- **Channel logos**: tiles show the channel's first letter until logos come (Milestone 2).
- **Icons per category**: the categories come from the sources, which name no icons.
- **Settings that would do nothing**: language (the app is Turkish only), subtitles and
  audio tracks, parental controls, themes. A row appears when its feature exists.
- **Pause, seek and a timeline** over live TV: no timeshift (CLAUDE.md, out of scope).
- **Real channel names or pictures**: the app ships no channel; screenshots use the
  synthetic test patterns.

Changed from the reference where the remote or the product asks for it:

- The reference's panel lists categories and channels side by side. Here the categories
  take the channels' place, one press away, so the panel stays a third of the screen.
- The pairing code has eight characters in two groups, as the server makes them.

## 8. Tests, and what the TV still has to show

- **JVM**: `RowSlotsTest` (the list geometry), `VideoFrameTest` (the picture's shape in each
  mode), `TopBarShownTest`, `FocusDrawnTest`, `SearchTextTest` (Turkish lower case),
  `SettingsFormatTest`, `ClockTest` (Turkey's time), `MainViewModelSettingsTest`.
- **TV emulator**, with the D-pad: `TvFocusTest`, `ChannelPanelFocusTest`,
  `ChannelManagementFocusTest`, `SettingsFocusTest`, `AccountScreensFocusTest`,
  `BrandSplashTest`, `UpdateScreenTest`; `FocusVisualTest` for the drawn focus, the large
  button included; `PhoneLayoutTest` for the touch layout. They cover the panel's
  visibility, focus and the playing marker, focus restored by channel key, the categories,
  search and favourites, the banner and its time, the dialog's actions, playback going on
  while layers open and close, the error, empty and loading states, the update screen over
  the app, and both layouts.
- **Screenshots**: `tools/showcase/capture.sh` drives the real app on a 1080p Android TV
  emulator (`docs/ui-showcase.md`).

To check on the Mi Stick, none of it done yet:

1. Lists: that rows stop whole and the focused row holds its place while a key is held.
2. The plum's depth, the panel's 96 % over bright and dark pictures, legibility from 3 m.
3. That the two entrances drop no frames over playing video.
4. The banner's and the clock's place against the TV's overscan.
5. Whether the remote has Menu and Info keys; the interface needs neither.
6. The update screen from 3 m: the percent and the megabytes legible, the bar's rose gold on
   the plum, the large button's focus (`docs/release.md` §8 has its steps).
