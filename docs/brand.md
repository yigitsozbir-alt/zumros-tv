# ZUMROS TV brand and design system

Status on 2026-12-10: the owner chose **direction B**: rose gold and blush on dark plum, a
geometric Z, and Manrope. The logo, palette, type, icon and banner below are applied. Still
to do on the TV itself: check the colours (TVs shift tones and crush near-black), the
legibility at 3 m, and that the intro adds no start-up time (§4).

The interface itself was rebuilt on 2026-12-11 from the owner's design reference:
`docs/design.md` describes every screen, the type scale and the focus as they are now. This
file keeps the brand: the logo, the launch flow, sign-in and pairing.

## 1. Where the brand lives

| What | File | State |
|---|---|---|
| Logo sources | `assets/branding/zumros-tv-symbol.svg`, `zumros-tv-horizontal-lockup.svg` | Final. The wordmark is outlined from Manrope SemiBold |
| Colours, sizes, motion timings | `app/src/main/java/tv/zumros/app/ui/theme/Tokens.kt` | Direction B; contrast in CLAUDE.md's table |
| Type | `ui/theme/Theme.kt`, `res/font/manrope_*.ttf` | Manrope 400/500/600/700 in the app's own scale, `ZumrosType` (`docs/design.md` §2); licence in `assets/licenses/manrope-OFL.txt` |
| The logo in the app | `ui/brand/BrandMark.kt` (`BrandMark`), `res/drawable/brand_symbol.xml` | The Z symbol (vector) beside the wordmark, or above it on the splash |
| The brand background | `ui/brand/BrandMark.kt` (`Modifier.brandBackground()`) | Plum, one soft rose light and two still lines, drawn once |
| The launch intro | `ui/brand/BrandSplash.kt` | The stacked logo settles in, a line of rose-gold light grows from its middle; about one second |
| Window background before Compose draws | `res/values/themes.xml`, `res/values/colors.xml` | The plum base colour, so no white flash |
| App icon and TV banner | `res/drawable/ic_launcher_foreground.xml`, `res/drawable/banner.xml` | Vectors from the logo: the symbol; the horizontal logo on plum (320×180 dp) |

### The logo

- The symbol is a Z: a rose-gold top bar and diagonal, and a bottom bar split by a gap
  parallel to the diagonal, its right part in blush. It was redrawn from the owner's
  reference: the first SVG read as "7." below 48 px, and the reference itself asked for it
  to be checked and thickened at that size.
- Wordmark: "ZUMROS" in white, "TV" in rose gold, as in the owner's exports; Manrope
  SemiBold, tracking −0.02 em.
- Background `#170F19`. Do not place the logo on a light background without a dark version,
  which has not been drawn.

### From the second set of reference screens (sidebar, banner, error)

This section and the next record what was taken from the reference screens of 2026-12-10.
The sidebar they speak of was replaced a day later by the floating channel panel, and the
error panel now offers **Tekrar dene** and **Kanal listesi** only. Where they differ from
`docs/design.md`, that file is right.

Applied: each channel row and the info banner show a tile with the channel's first letter,
where its logo will go (`ChannelMonogram`); the banner has a large rose-gold number, the tile
and a divider; the playback error panel has a drawn warning sign, the title "Bu kanal şu anda
açılamadı" and the reason below it. The rows' focus border, the playing channel's bar and
number, and the favorite star already matched.

Not yet, because the features are not built: channel logos (Milestone 2), what is on now
and next (EPG, Milestone 4), and icons per category (the categories come from the playlists,
so they have no fixed icons). The clock and date came with the third set, below.

### From the third set of reference screens (2026-12-10)

Applied: the wordmark's "ZUMROS" is white, per the owner's exports (the app, the TV banner
and the horizontal logo); the splash's line is a line of light that grows from its middle;
the pairing code sits in a rose-gold frame, in rose gold; the logo is at the top of the
sidebar, in place of the "Kanallar" title; a clock and date show at the top right while the
banner or the channel list is on screen, with the logo at the top left beside the banner; the
playback error panel has **Kanal listesi** between Retry and Next channel; the connection
screen has a drawn no-network mark; the favourite star is rose gold. The clock reads the
device's clock and wakes once a minute, only while it is on screen: it is not background work.

Not applied:

- Programme lines and times ("Şimdi", "Sonra"): they need EPG (Milestone 4).
- An icon per channel or category: they need logos (Milestone 2); the tiles stay letters.
- The selector's arrows: they would change how categories are chosen, which is the owner's
  decision (the panel, K10).
- Icons in buttons: the app has no icon set.
- A rose warning triangle: error icons keep the `error` colour.
- The export's Z path: it reads as "7." at small sizes, and the reference screens match the
  repository's symbol.

### What the reference screens show that the app does not take

- A photo of real people and a real channel's logo: never used; the app ships no channel.
- Pause, a progress bar and subtitles over live TV: out of scope (no timeshift).
- A category menu with icons: the sidebar keeps its confirmed layout (one column of channels,
  the categories in their own panel); only its colours change.
- A 6-character code with a copy button: the code is 8 characters, and nothing is copied on a TV.

Screens use only these tokens and components. No screen draws the brand itself.

## 2. Flow at launch

1. **Window background**: the base colour from the theme, at once.
2. **Brand intro** (`BrandSplash`, in `MainActivity`): played once per launch. Meanwhile the
   `MainViewModel` restores the encrypted session, applies Remember me, and starts the last
   channel underneath. The intro leaves when it has played *and* the first screen is known
   (`startupComplete`); it never waits for the network. If starting takes longer than the
   intro, a small progress indicator shows under the mark. Keys other than Back wait until
   the intro has gone, and screen readers do not reach the screen below it.
3. **Session check** (`MainViewModel.restore`):
   - a remembered session opens straight into the last channel, or the source list;
   - a session not remembered (Remember me was off) is signed out with the server in the
     background, and the sign-in screen opens;
   - no session: the sign-in screen; in the release build, the pairing screen (§3);
   - a device the server has revoked: sign-in, with the reason; in the release build, the
     pairing screen with a new code and the reason.
4. **No network at all**: the connection screen replaces a sign-in or a source list that
   cannot work without one. It goes away by itself when a network appears; then a source
   that failed is opened again and a stream that failed is retried, on the same channel.
   Only the absence of a network counts, never Android's validation of it, so a network
   that blocks Google's check never stops sign-in.
5. **Server errors** keep the user on a screen that says what happened, with an action:
   the sign-in error panel, the Sources screen's status and Check again, or the playback
   error panel.

## 3. Sign-in screen

- Wide screens (a TV, a phone turned sideways; from 720 dp): the brand, "Tekrar hoş geldin",
  "Devam etmek için giriş yap" and the legal notice on the left; the form in a card on the
  right. On the TV nothing needs to scroll.
- An upright phone: the same parts stacked, scrolling above the keyboard.
- The form: the sign-in way (username and password, or a code from another device), the
  server address only when the build has none, the fields, then **Parolayı göster** and
  **Beni hatırla** side by side as large checkboxes, the error panel, and **Giriş yap**.
- D-pad: Down from the password reaches Show password, Right reaches Remember me, Down
  reaches Sign in. Focus starts on the first thing left to fill in.
- While signing in, the button keeps focus, shows progress inside it, and ignores presses.
- Errors appear in a panel marked with the error colour, announced by screen readers.
- The owner chose a Turkish-only interface (2026-12-10), so the labels the brief gave in
  English are in Turkish: "Welcome Back" → "Tekrar hoş geldin", "Sign in to continue" →
  "Devam etmek için giriş yap", "Remember Me" → "Beni hatırla", "Sign In" → "Giriş yap".

### The release build: pairing instead of a password (owner, 2026-12-10)

The release APK is made for one TV, Zümra's, and asks nothing of her. `BuildConfig.PAIRING_ONLY`
is true in release builds: the sign-in screen is then `PairingScreen`.

1. After the intro the TV shows "Bu TV hazırlanıyor" and a code, `XXXX-XXXX`, large and spaced.
2. The administrator opens the panel → Cihazlar → **TV eşleştir**, types the code and picks
   Zümra's account.
3. Within 5 seconds the TV opens on her account: the welcome, then her channels. Every later
   start goes from the intro straight to the last channel.
4. A code not approved in 15 minutes expires: **Yeni kod al** takes focus, and the next
   start of the app makes a new code by itself.
5. Revoked in the panel, the TV stops, says so, and shows a new code.

There is no password form in the release build, so Beni hatırla does not apply there: a
paired TV stays signed in until it is revoked. Debug builds keep the password form for the
tests and the showcase. Started with `--ez pairing true`, a debug build pairs as the release
build does (`PairingMode.kt`): the showcase shows these screens that way, against a local
Worker. The switch can only take the password form away, and release builds never read it.
How it is secured: `docs/security.md` §4.

### Remembered session

- The device's token is kept encrypted with an Android Keystore key
  (`noBackupFilesDir/account.bin`); the password is never stored or sent (PBKDF2 on the
  device, `docs/security.md`). Device tokens do not expire; a revoked device gets `401`
  and loses every account file at once.
- **Beni hatırla** is on by default and is kept in settings (`remember_session`). Off, the
  session lasts until the app's process ends; the next start signs the device out with the
  server and asks to sign in again. A sign-in started while that sign-out runs waits for it.

## 4. Motion

CLAUDE.md allows motion only where it serves a function. The brand intro is the one
exception the owner asked for: it plays once per launch, in about a second
(`ZumrosMotion.SPLASH_*`), runs while the app starts anyway, and every animated value is
read in the draw phase, so it never recomposes per frame. It never loops and never runs
while video is on screen. Other motion stays as before: focus scale, progress indicators.

The device has not measured it yet. On the Mi Stick, check that the intro adds no time to
cold start to first frame (`reportFullyDrawn`) and that it drops no frames.

## 5. Still open

1. **On the TV**: the palette, the plum's depth and the 3 m legibility, then the tokens tuned.
2. **A light version of the logo**, if it is ever needed (the panel, printed material).
3. **The admin panel** keeps its own look; it can take the palette later.
