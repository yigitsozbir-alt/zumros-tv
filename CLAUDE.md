# ZUMROS TV

ZUMROS TV is an **Android TV application**: a 10-foot, remote-controlled UI for
televisions and set-top boxes (Android TV / Google TV), built in Kotlin with
Jetpack Compose for TV.

## Status

Pre-development. The repository contains only agent setup: this file and the
vendored skills in `.claude/skills/`. No Gradle project exists yet, so there are
no build or test commands. When the project is bootstrapped, add them under
**Commands** below.

### Open product decisions

Don't invent answers to these. Ask the user, then record the answer here
before building anything that depends on it.

- Content scope: what the user browses and watches, and which backend or API supplies it.
- Whether playback is in scope: formats, live vs on-demand, DRM.
- Application ID / package name.
- `minSdk`, and whether the app is TV-only or also ships on phones and tablets.
- Supported locales.
- Accounts and authentication model.

## Agent skills

`.claude/skills/` holds 21 skills from
[rcosteira79/android-skills](https://github.com/rcosteira79/android-skills)
v5.9.0 (MIT). License and credits are in
`.claude/skills/ANDROID_SKILLS_ATTRIBUTION.md` and `.claude/skills/LICENSE-android-skills`.

- Load **`android-dev`** for any Android work. It routes to the specific skills.
- **Naming:** these are installed as project skills, not as a plugin, so they
  load under bare names. Where a skill says `android-skills:compose`, load `compose`.
- Key references for TV:
  - `compose/references/focus-navigation.md`: D-pad, `androidx.tv.material3`, focus restoration, focus traps, focus tests.
  - `compose/references/lists-scrolling.md` and `compose/references/performance.md`.
- `android-ux` targets phones, tablets and foldables with Material 3. Its touch-target
  and foldable guidance does not apply to TV. Where it conflicts with the
  design principles below, this file wins.
- Not used unless scope changes: `koin` (we use Hilt), `rxjava-migration` (no
  RxJava), `kmp-boundaries` and `kmp-ktor` (Android-only, not KMP), `pdf-annotations`.
- **Don't edit files under `.claude/skills/`.** They are vendored upstream
  copies. Put project rules in this file. Update steps are in the attribution file.

## Tech stack

These are the `android-dev` house defaults, adapted for TV. Change one only
with a reason recorded here.

| Area | Choice |
|---|---|
| Language / build | Kotlin, Gradle Kotlin DSL, version catalog `gradle/libs.versions.toml`, convention plugins in `build-logic/` (`android-gradle-logic`) |
| UI | Jetpack Compose + `androidx.tv:tv-material` (`androidx.tv.material3`) for focusable TV components |
| Lists | Compose Foundation `LazyRow` / `LazyColumn`. **Never** `TvLazyRow` / `TvLazyColumn`, which are deprecated and removed upstream |
| Not used | Leanback (`androidx.leanback`), XML layouts, Fragments, LiveData, RxJava, kapt |
| Architecture | Single Activity; MVVM with the `UiState` + effects split from `android-dev` |
| DI | Hilt + KSP |
| Async | Kotlin Coroutines + Flow |
| Navigation | Type-safe Compose navigation with `@Serializable` routes. Choose Navigation 3 or Navigation Compose at bootstrap (`compose/references/navigation.md`) and record the choice here |
| Network | Retrofit + OkHttp + `kotlinx.serialization` (`android-retrofit`) |
| Local data | Room for structured data, DataStore for preferences (`datastore`) |
| Paged catalogues | Paging 3 (`paging`) |
| Images | Coil 3 (`coil-compose`) |
| Playback | AndroidX Media3 (ExoPlayer + MediaSession), only if playback is confirmed in scope |

## Architecture

### Modules

This is the planned layout. Create a module when it gets its first real
code, not before.

```
:app                 Application, single MainActivity, navigation host, DI root
:core:model          Pure Kotlin domain models, no Android dependencies
:core:data           Repositories: public interfaces, internal implementations
:core:network        Retrofit services and DTOs
:core:database       Room
:core:datastore      Preferences
:core:designsystem   ZUMROS TV theme, design tokens, focus-aware components on tv-material
:core:ui             Shared composables
:core:testing        Fakes, test rules, test data
:feature:<name>      One per screen or flow (for example home, details, search, settings)
build-logic/         Convention plugins
```

### Rules

- `:feature:*` modules never depend on each other. Navigation between features is wired in `:app`.
- `:core:model` has zero Android dependencies.
- Declare everything at the lowest visibility that compiles (`modularization`):
  implementations stay `internal` behind `public` interfaces.
- Data flows Composable → ViewModel → repository → data sources.
- The repository is the error boundary. It maps exceptions to a sealed
  `DataError`, and platform exceptions never reach a ViewModel (`android-data-layer`).
- Each screen exposes one immutable `UiState` as `StateFlow`, modelling loading,
  content, empty and error explicitly.
- One-shot effects use `Channel(Channel.BUFFERED).receiveAsFlow()`, not `SharedFlow` (`android-dev`, `kotlin-flows`).
- The screen composable collects state and effects. The content composable is
  pure (state + actions), private and previewable.
- Inject `CoroutineDispatcher`s. Never hard-code `Dispatchers.IO` / `Dispatchers.Main`.
- Keep `PagingData` in its own `Flow`, never inside `UiState` (`paging`).

### Android TV platform requirements

- Manifest declares `<uses-feature android:name="android.software.leanback">`
  (`required="true"` if TV-only) and `android.hardware.touchscreen` with
  `required="false"`.
- Don't require hardware that TVs lack: touchscreen, camera, telephony, GPS.
- The launcher activity has the `android.intent.category.LEANBACK_LAUNCHER`
  category. The application has an `android:banner` home-screen banner (320×180 px at xhdpi).
- Back always works. On a sub-screen it returns to the previous screen. On the
  app's root screen it leaves the app. Never swallow Back.
- If playback is in scope: handle remote media keys through a Media3 `MediaSession`,
  keep the screen on only while playing, and pause when the app stops or loses audio focus.

## Design principles (10-foot UI)

1. **Focus is the primary input.** Every interactive element shows a clear,
   high-contrast focused state (tv-material scale, border or glow), so the user
   always knows where focus is. Never infer focus from selection.
2. **Predictable D-pad movement.** Rely on spatial focus search. Override
   `focusProperties` only on edges that are actually broken. Rows must not trap
   left/right at their ends.
3. **Every screen sets initial focus**, requested from a `LaunchedEffect` keyed to
   the content being loaded, never `LaunchedEffect(Unit)`.
4. **Restore focus by stable id, not index**, after Back, refresh and paging.
5. **Dialogs and menus trap focus** and request initial focus on a child.
6. **Overscan-safe layout:** keep essential content inside 48 dp horizontal and
   27 dp vertical margins. Background art may bleed to the edges.
7. **Legible from across the room.** Use tv-material typography, short text and
   a dark theme by default. Avoid large bright-white areas.
8. **No touch or hover assumptions.** The 48 dp touch-target rule doesn't apply.
   Visible focus does.
9. **Throttle held keys.** A held remote fires 10+ events per second. Throttle
   the expensive response (scrolling, loading), not the key handler.
10. **Tokens only.** Colours, type, shapes, spacing and elevation come from
    `:core:designsystem`. No raw colour or dp literals in feature code.
    Transcribe designs exactly (`compose/references/design-to-compose.md`).
11. **Built for low-end hardware.** Budget sticks and set-top boxes have weak CPUs
    and little RAM. Give every lazy item a stable `key` and a `contentType`,
    size image requests to the displayed size, and add baseline profiles for
    startup and browse scrolling.
12. **Accessible.** Content descriptions on meaningful images and icon-only
    buttons. Screens must work with TalkBack driven by the D-pad.

## Testing requirements

- **Test-first** (`android-testing`). No production code without a failing test
  first. A bug fix starts with a test that fails because of the bug.
- Use the smallest test that proves the behaviour (shape table in `android-testing`).
- Every feature ships with:
  - **ViewModel unit tests** for state transitions and effects, using fakes and
    `runTest`. Pass `mainDispatcherRule.dispatcher` into `runTest` so both share
    one scheduler.
  - **Repository tests**, including error mapping to `DataError`.
  - **Compose UI tests** on the content composable, using the v2 test APIs
    (`androidx.compose.ui.test.junit4.v2`) and semantics-first selectors.
    Use `testTag` only as a fallback.
  - **D-pad focus tests** using `performKeyInput` + `assertIsFocused()`. Cover
    initial focus, row-to-row movement, focus restoration by id (refresh with a
    shuffled list) and modal focus traps. Click-only tests don't count for TV UI.
  - **Screenshot tests**, one per meaningful state (loading, empty, error,
    content), including a focused item. They must be deterministic: fixed data,
    frozen clock, fake image loader. Choose the tool at bootstrap and record it here.
- Fakes over mocks. Shared fakes live in `:core:testing`.
- Never skip, disable or delete a test to get a green build.
- Before saying a change is done, run the unit tests and lint. Run instrumented
  tests on an Android TV emulator when one is available. If they were skipped,
  say so.

## Development rules

- Read `android-dev` and the relevant specialised skill before writing code in its area.
- Once code exists, follow its conventions over skill defaults, and flag any
  inconsistency rather than silently overriding it.
- **Minimal dependencies.** Add a library only when a feature needs it, through
  the version catalog, and give the reason in the commit message.
- **No secrets in git.** API keys and signing configs live in `local.properties`,
  environment variables or CI secrets, never in source or `build.gradle.kts`.
  Keystores are never committed.
- All user-facing text lives in `strings.xml`. No hardcoded copy in composables.
- Comments explain a non-obvious *why* only (`android-dev` comment rules).
- Verify UI changes on an Android TV emulator or device by driving them with
  the D-pad (for example `adb shell input keyevent KEYCODE_DPAD_DOWN`), not touch.
- Make small, focused commits with imperative subjects. Never commit build
  outputs or IDE files. Work on the branch assigned to the session and never
  force-push shared branches.

## Commands

None yet. Add the build, unit test, lint, screenshot test and instrumented test
commands here when the Gradle project is created.
