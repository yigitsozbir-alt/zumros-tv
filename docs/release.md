# Releasing ZUMROS TV

How the owner builds signed APKs, installs them on the TV and phones, and publishes the
backend and panel. No signing key or secret is in this repository, and nothing has been
published from it.

## 1. What CI builds

Every push runs `.github/workflows/android.yml` and `backend-web.yml`. Their artifacts (on
the run's page in GitHub Actions, kept 30 days):

| Artifact | Contents | Use |
|---|---|---|
| `zumros-tv-debug-apk` | `app-debug.apk` | Testing. Has the metrics overlay, the test channels and LeakCanary; signed with a debug key |
| `zumros-tv-release` | `app-release.apk` (or `app-release-unsigned.apk`), `app-release.aab`, `mapping.txt` | The APK to install; the bundle for an app store; the R8 mapping to read a release stack trace |
| `zumros-tv-admin-web` | the built panel (`admin/dist`) | What the Worker serves; built again by `docs/deployment.md` §4 |
| `zumros-tv-worker-bundle` | the Worker as `wrangler deploy` would upload it, with the migrations | A check that the backend builds; deploy from source as in `docs/deployment.md` |

The run summary lists each APK and bundle with its SHA-256, and says whether the release
files are **signed** or **unsigned**. An unsigned APK cannot be installed.

The release build uses the server address from the repository variable
`ZUMROS_API_BASE_URL` (`docs/deployment.md` §7). Without it, the app asks for the address on
its sign-in screen.

## 2. The signing key (once)

Android installs an update only if it is signed with the same key as the installed app.
Create the key once, on your own computer, and keep it for as long as the app exists:

```bash
keytool -genkeypair -v -keystore zumros-release.jks -alias zumros \
  -keyalg RSA -keysize 4096 -validity 10000
```

keytool asks for a store password and the name details. Save `zumros-release.jks`, its
alias and its passwords in your password manager and in one offline backup. **If the key is
lost, no update can be installed over the app:** it has to be uninstalled first, which
deletes what it keeps on the device (the account then syncs back after sign-in). Never
commit the key, attach it to an issue or send it in a chat.

**Without a computer.** The **Release key** workflow (`.github/workflows/release-key.yml`)
makes the key on a GitHub runner instead. Every step works in a phone's browser, signed in to
GitHub. The workflow must be on the default branch before it can be run.

1. Let your password manager suggest a strong password (the script needs at least 20
   characters; the iPhone's suggested passwords have 20) and keep it there. Do not choose
   one yourself.
2. Add it as the secret `ZUMROS_RELEASE_STORE_PASSWORD` (§3).
3. **Actions → Release key → Run workflow.** It refuses to run once
   `ZUMROS_RELEASE_KEYSTORE_BASE64` holds a key, so an existing key is never replaced.
4. On the run's page, download the **zumros-release-key** artifact at once: it is kept for
   one day, and while the repository is public anyone can download it. It holds
   `zumros-release.jks` and `zumros-release.jks.base64.txt`.
5. Keep `zumros-release.jks` in your cloud storage and in one other place. Note the
   certificate SHA-256 from the run summary.
6. Open `zumros-release.jks.base64.txt`, copy all of it and paste it as the secret
   `ZUMROS_RELEASE_KEYSTORE_BASE64`. Add `ZUMROS_RELEASE_KEY_ALIAS` = `zumros` and
   `ZUMROS_RELEASE_KEY_PASSWORD` = the same password.
7. Delete the artifact on the run's page, as soon as the key is saved in two places.

The trade-off: the key exists for a few minutes on a runner GitHub provides, and until the
artifact is deleted anyone can download it if the repository is public (only people with
access to it, if it is private). The key file is encrypted with the password, which never
leaves the secrets and never appears in the logs; a long random password makes guessing it
infeasible. If the password were ever shown to anyone, make a new key (§2); the installed app
then has to be uninstalled before the new build can be installed.

## 3. Let CI sign the release

In GitHub: the repository's **Settings → Secrets and variables → Actions → Secrets → New
repository secret**:

| Secret | Value |
|---|---|
| `ZUMROS_RELEASE_KEYSTORE_BASE64` | The key file in base64: `base64 -w0 zumros-release.jks` (on macOS: `base64 -i zumros-release.jks`) |
| `ZUMROS_RELEASE_STORE_PASSWORD` | The store password |
| `ZUMROS_RELEASE_KEY_ALIAS` | `zumros`, or the alias you chose |
| `ZUMROS_RELEASE_KEY_PASSWORD` | The key password (the store password if keytool did not ask) |

The next run writes the key to the runner's temporary folder, which is deleted with the
runner, and signs `app-release.apk` and `app-release.aab`. GitHub masks the values in logs.
Workflows triggered from forks do not receive these secrets.

**Building on your own computer instead** (JDK 21, Android SDK with platform 37.2):

```bash
export ZUMROS_RELEASE_KEYSTORE=/path/to/zumros-release.jks
export ZUMROS_RELEASE_STORE_PASSWORD=…  ZUMROS_RELEASE_KEY_ALIAS=zumros  ZUMROS_RELEASE_KEY_PASSWORD=…
./gradlew assembleRelease bundleRelease -Pzumros.apiBaseUrl=https://…
```

Check the signature before installing:
`$ANDROID_HOME/build-tools/<version>/apksigner verify --print-certs app-release.apk`.

## 4. Install on the TV (Mi Stick or any Android TV)

1. On the TV: **Settings → Device Preferences → About**, select **Build** seven times to
   turn on Developer options; then in **Developer options** turn on **USB debugging** (on
   the Mi Stick it also allows debugging over the network).
2. Find the TV's IP address: **Settings → Network & Internet** → your network.
3. On a computer on the same network, with Android platform-tools:
   ```bash
   adb connect <tv-ip>:5555        # accept the prompt on the TV
   adb install -r app-release.apk
   ```
4. ZUMROS TV appears in the TV's apps row. Open it and sign in.

Without a computer: copy the APK to a USB stick, or use an app that sends files to the TV,
and open it with a file manager on the TV; the TV asks you to allow installing from that
file manager once.

From a phone only:
1. In the phone's browser, download the artifact (`zumros-tv-release`, or
   `zumros-tv-debug-apk` for testing) from the run's page.
2. Open the zip and upload the APK to Google Drive.
3. On the TV, install from Google Play a file manager that opens Google Drive, for example
   X-plore File Manager.
4. Open the APK from Drive in it. Allow that file manager to install apps when the TV asks.

This route needs no developer options.

**Switching between debug and release builds:** they are signed with different keys, so
`adb install` refuses one over the other. Uninstall first (`adb uninstall tv.zumros.app`);
this signs the device out and deletes its cached data.

## 5. Install on an Android phone

Install the same `app-release.apk` (open it on the phone, or `adb install -r`). The phone
gets the touch layout, and **ZUMROS TV has its own icon in the phone's app drawer** (owner,
2026-12-11, replacing the decision of 2026-12-09 to have none). It is the same Z as the TV's
tile, and on Android 13 and later it follows the phone's themed icons.

The icon and the TV's tile are the only launcher entries in every build: debug builds turn
LeakCanary's own icon off. `tools/launcher/check.sh` checks this, and a real start of both
builds, on a phone and an Android TV emulator (`docs/testing.md`). It has not been tried on
a real phone or on the Mi Stick.

## 6. The app bundle

`app-release.aab` is only needed to publish in an app store. Publishing anywhere is a
separate decision and has not been done. Sideloading uses the APK.

## 7. Release checklist

1. All checks are green on the pull request: Android (unit tests, lint, debug and release
   builds, emulator tests), Backend, web and integration (backend tests, panel tests and
   build, end-to-end, live scenario, Worker bundle, secret scan).
2. The pull request is reviewed and merged by the owner. Nothing is merged into the default
   branch before that.
3. Raise `versionCode` (and `versionName`) in `app/build.gradle.kts` for every APK that
   will be installed over an older one.
4. Deploy the backend and panel from the merged code (`docs/deployment.md` §9).
5. Take the signed APK from the default branch's CI run; check its SHA-256 against the
   run summary.
6. Install on the TV and a phone; go through `docs/testing.md` §8.
7. Record the device measurements in `docs/architecture.md` §8.


## 8. Publishing a version for OTA

The **Publish ZUMROS TV release** workflow publishes a signed APK and a small `update.json`
manifest as GitHub Release assets. It is deliberately manual; pushing code or merging a PR
never publishes an installable release. It has never been run.

1. Merge reviewed code into the default branch and wait for all required CI checks.
2. Update `versionCode` (always higher than every version already published or tagged) and
   `versionName` in `app/build.gradle.kts`. The release tag must be exactly `v` followed by
   `versionName`, for example `v0.2.0`.
3. Create and push that tag on a commit contained in the default branch.
4. In **Actions → Publish ZUMROS TV release → Run workflow**, enter the tag and release
   notes. One run at a time: a second waits for the first to end.
5. What the workflow checks, in this order. Any failure stops it before anything is public.
   - The tag looks like `v1.2.3`, is `v` followed by the `versionName` of its own source
     (`tools/release/source-version.sh`), is a tag and not a branch of the same name, and its
     commit is on the default branch.
   - The release scripts' own tests (`update-manifest-test.sh`, `release-checks-test.sh`).
   - No release of this tag exists, not even a draft. The `versionCode` of every version
     published before is read: every release that is not a draft, from its `update.json`, and
     every other `v*` tag, from its `app/build.gradle.kts`, as a release withdrawn while its
     tag stayed may be installed somewhere (`published-versions.sh`). A published release
     without a readable `update.json` stops the run.
   - Unit tests, lint and the signed release build. The key is written to the runner's
     temporary folder for the build alone and deleted right after it, whatever its outcome;
     the checkout keeps no token, and no step prints a secret.
   - `apksigner verify` (an unsigned APK stops here). `update-manifest.sh` writes the manifest
     from what the build tools report about that APK: its version, its SHA-256 and its one
     signing certificate. `verify-release.sh` then refuses unless the manifest is that one,
     byte for byte, the package is `tv.zumros.app`, its one signing certificate is the release
     key's, pinned in `tools/release/release-certificate.sha256`, and its `versionCode` is
     higher than every one read above.
   - The release is made as a **draft**, which only people with write access to the
     repository can see; `--verify-tag` never makes a tag.
   - `publish-draft.sh` reads both files of the draft back and compares them with the checked
     ones, byte for byte. Only then is the draft published and made the **latest** release.
     It then reads the release back as the app does: if another release stays the latest, or
     github.com does not serve the same files, the release is made a draft again, which the
     app takes for no release, and the run fails.
   - A run that fails, or is cancelled, once it has begun to make the draft deletes the drafts
     of its tag (`discard-draft.sh`): drafts of a version tag belong to this workflow, so make
     none by hand. A published release and the tag are never deleted.

The release workflow neither deploys the backend nor installs anything.

### What the app does with a release

Only release builds ask GitHub. A debug build never does; it can show the update screen as a
preview for the UI showcase (`--es update_preview <state>`, `UpdatePreview.kt`).

**When it asks.** Only while the app is on screen: never in the background, never by polling
(`core/update/UpdateFlow.kt`).

- 3 s after the app opens, so the last channel starts first.
- On every return to the app while the update screen waits for the viewer (an offer, or a
  failure with **TEKRAR DENE**), at most once every 15 s (`MIN_CHECK_GAP_MS`): a release
  withdrawn meanwhile lets the app go at once.
- Otherwise, on returning to the app once an hour has passed since the last check.
- After a check that could not reach the release: on returning once 5 minutes have passed, or
  when the network comes back. That check keeps 15 s after the last one, waiting for the rest
  if it must: a TV whose Wi-Fi connects just after the app starts still finds the update, and
  a network that keeps dropping causes one check per 15 s at most.
- At **TEKRAR DENE**, before anything else (below).

A check never downloads: only the viewer's **GÜNCELLE** or **TEKRAR DENE** does.

A check reads `releases/latest` and that release's `update.json`, each bounded to 256 KiB.
Only the first is a request to GitHub's API, which answers at most 60 unauthenticated requests
an hour from one address. An hour between checks while the app is open keeps two devices far
below that; the 15 s gap bounds the checks a viewer's own returns and a dropping network can
cause.

The answer is one of three, kept apart (`UpdateLookup`):

- **An update:** a release newer than the installed app, whose manifest passes every check
  below and names the installed app's own signing certificate.
- **Up to date:** no release (`404`, `410`), or one that offers nothing this app can install: a
  manifest that fails a check, a version that is not newer, or another signing certificate
  than the installed app's. A release signed with another key is never even offered: Android
  would refuse to install it over the app.
- **Unreachable:** no network, a refused or busy server (including GitHub's limit), or an answer
  that is too long. Only an answer from the release closes or opens the app: an unreachable
  check changes neither.

**The update is mandatory.** A release newer than the installed app puts the update screen in
front of everything (`UpdateGate`, `docs/design.md` §3.11):

- The app below gets no focus and no key, and TalkBack does not read it.
- Playback is held: the player is released until the update lets the app go
  (`MainViewModel.holdPlayback`).
- Back leaves the app for the home screen, as Back from the picture does.
- A newer release replaces the one on offer. A release that is withdrawn, or that no longer
  offers anything this app can install, lifts the block at the next check: playback resumes,
  and the update's files are deleted.

**The steps.** The large **GÜNCELLE** button has focus when the screen appears, and keeps
focus and its place through every step. While a step runs, the button names it and ignores
presses.

1. **Download** into `cacheDir/updates/download.tmp`, at most 200 MiB. The screen shows the
   percent, a progress bar and the megabytes received; when the server gives no size, only
   the megabytes.
2. **Verification** before anything reaches Android (`UpdateVerifier`, `UpdateDirectory`):
   - the file's SHA-256 is the manifest's;
   - the system reads a package from the file, and its package ID is the installed app's;
   - its `versionCode` and `versionName` are the manifest's, and the `versionCode` is higher
     than the installed app's (never equal, never lower);
   - it has exactly one signing certificate: the manifest's, and the installed app's.

   A file that fails any check is deleted, and the screen says nothing was installed. A file
   that passes is kept as `zumros-<versionCode>.apk`; everything else in the directory is
   deleted.
3. **Android's permission.** Where Android does not yet let ZUMROS TV install apps, the app
   opens Android's "install unknown apps" setting for ZUMROS TV, or else that setting's list of
   all apps. Coming back without allowing it shows **Kurulum izni verilmedi**, and
   **TEKRAR DENE** opens the setting again.
4. **Android's installer** opens with the kept package. The FileProvider grants it read access
   to that one file only. The installer asks the viewer itself; the app installs nothing, and
   never tries to answer or skip that question. The kept package is verified again before
   every attempt, and one that no longer passes is downloaded anew.
5. **Cancelled or failed in the installer:** the installer returns to the app, which shows
   **Kurulum tamamlanmadı**. The app and its data are as they were. **TEKRAR DENE** asks the
   release again, then verifies the kept package again and reopens the installer.
6. **Installed:** Android replaces the app in place and ends its process. An update signed by
   the same key keeps the app's data: the pairing, favorites, numbering, settings and last
   channel. The next start empties `cacheDir/updates` before its first check.

**No endless wait.** A failure stays on the screen with **TEKRAR DENE**, focused, until the
viewer presses it.

- A download fails when no data arrives for 30 s, and any download after 5 minutes in all
  (`HttpClients.playlist`; the release APK built on 2026-12-16 is 4.5 MB).
- The permission and installer steps last until the viewer leaves Android's screen, which
  returns to the app.

**TEKRAR DENE asks the release first.** The button reads **Denetleniyor** under the title
**Güncelleme denetleniyor** while `releases/latest` and its manifest are read again. Then:

| The release says | After a failed download, or a failed check | After a failed verification | After the permission, the installer or a device that cannot install |
|---|---|---|---|
| The same update | Downloads it | The app opens: that package was refused | Verifies the kept package again and goes on from there |
| A different update | Downloads that one | Downloads that one | Downloads that one |
| Nothing to install (withdrawn, not newer, another key) | The app opens | The app opens | The app opens |
| Nothing: unreachable | **Sürüm bilgisi alınamadı**, with **TEKRAR DENE** | The app opens | Verifies the kept package again and goes on from there |

- **Sürüm bilgisi alınamadı** says the update server could not be reached and that the app
  and its data are as they were. The app stays closed: only an answer may open it. A return
  to the app or the network coming back asks again, and an answer turns it back into the
  offer, or lets the app go.
- **A package that failed verification is not downloaded again** in that session: the same
  release would send the same file. The screen says nothing was installed and that, if no
  valid update is found, the app opens. A release that replaces the package (another
  SHA-256) is offered again. The next start of the app offers the release anew, and the
  package is downloaded once more only if the viewer presses **GÜNCELLE**.

**A device that cannot install.** Where the device has no screen for that setting, or no
installer, the screen says **Güncelleme bu cihazda kurulamıyor** and offers
**Şimdilik devam et** beside **TEKRAR DENE**. Going on opens the app without the update for
the rest of the session and deletes the downloaded package; a still newer release is offered,
and the next start asks again. Apart from a release that offers nothing this app can install,
this is the only way past the update screen without installing.

**Never done:** installing without Android's own question, offering or handing over an equal
or older version, reading or deleting any file outside `cacheDir/updates`, deleting any of the
viewer's data.

The manifest carries both the APK SHA-256 and the release signing certificate SHA-256.
Nothing is offered for older or equal versions, a manifest/tag mismatch, unexpected GitHub
asset URLs, a malformed manifest, or a certificate that is not the installed app's only
signing certificate. A downloaded file is refused for a different package ID, a version
mismatch, a checksum mismatch, or any signer that does not match both the manifest and the
installed app. A certificate fingerprint supplied by a downloaded APK alone is never accepted.

### What is tested, and what is not

- The rules are plain Kotlin in `core/update`, tested on the JVM:
  - `UpdateFeedTest` (36): which release and manifest are accepted, a release signed with
    another key than the installed app's never offered, and a missing file told apart from one
    that could not be fetched.
  - `UpdateVerifierTest` (15): which downloaded file may go to the installer.
  - `UpdateDownloaderTest` (25): bounded downloads, progress, cancellation.
  - `UpdateDirectoryTest` (14): what is kept, what is deleted, and that nothing outside the
    directory is read or deleted.
  - `UpdateFlowTest` (53): when it checks, the block, each step, each failure, TEKRAR DENE
    asking the release first and each of its answers, every return to the update on screen,
    the 15 s gap and the network's check that waits for it, a refused package not downloaded
    again, the permission, the installer's answers, the device that cannot install, a
    withdrawn or replaced release.
- The app's side, on the JVM:
  - `MainViewModelTest`: 6 tests for the held playback.
  - `UpdateViewModelTest` (2): the screen's presses reach the flow, and closing the ViewModel
    stops a download.
  - `OpenFirstTest` (4): the first of Android's screens that opens.
  - `UpdateFormatTest` (3) and `UpdatePreviewTest` (3).
- `tools/release/update-manifest-test.sh` runs the manifest script on stand-in files; what
  it prints is `app/src/test/resources/update/update.json`, the fixture `UpdateFeedTest`
  reads. The workflow that writes the manifest and the app that reads it share that file.
- `tools/release/release-checks-test.sh` (62 checks) runs the workflow's other checks against
  a stand-in for GitHub and a throwaway git repository: the tag against its source, the
  versions published before, the pinned certificate, the draft's files, publishing it as the
  latest, making it a draft again when its public files differ, and deleting a failed run's
  draft and nothing else. Both scripts' tests run on every push, in the secret-scan job, and
  again in the workflow before it builds.
- On the TV emulator, with the D-pad:
  - `UpdateScreenTest` (16): GÜNCELLE focused at first, the two versions, the percent, bar and
    amount while the button keeps focus, each step's text, **Denetleniyor** while TEKRAR DENE
    asks the release, each failure with TEKRAR DENE focused, **Sürüm bilgisi alınamadı**,
    **Şimdilik devam et** only where the device cannot install, an app below that gets no
    focus, key or reading, focus back where it was when the update lifts, and Back.
  - `FocusVisualTest`: 2 cases for the large button.
  - `OtaPackageFactsTest` (7): how the system describes the installed app and a package file,
    that only a file in the update directory gets an installer request, the order of the
    setting's requests, and that a copy of the installed package never passes as an update.
- The UI showcase's shots 53 to 58 show the screen from the debug build's preview, not from a
  real release.
- Not tested anywhere:
  - the publishing workflow against GitHub itself (it has never run; its scripts are tested
    against a stand-in);
  - a real download from a real release;
  - Android's "install unknown apps" setting and its installer: no test opens them;
  - an update over an installed app and its data;
  - anything on the Mi Stick.

  No release has been published.

### On the Mi Stick: to do, nothing here has been done

Needs a published release with a higher `versionCode` than the installed app, which is the
owner's decision. Drive every step with the remote.

1. Install the first build that has this updater by hand, as before (§4). Note its version.
   Pair it, set a favorite and a number, watch a channel.
2. With a newer release published, start the app:
   - the last channel starts, and a few seconds later the update screen covers it;
   - the sound stops, and **GÜNCELLE** has focus;
   - the D-pad cannot reach the app below, and Back goes to the TV's home screen;
   - opened again, the app shows the update screen again.
3. **GÜNCELLE**: the percent, the bar and the megabytes move. Unplug the network during the
   download: **Güncelleme indirilemedi** with **TEKRAR DENE**, which works once the network is
   back. Note how long the failure took to show.
4. The first time, Android's "install unknown apps" setting for ZUMROS TV opens. If this stick
   has no such screen, the app says **Güncelleme bu cihazda kurulamıyor** with
   **Şimdilik devam et**. Record that: it decides whether updating from inside the app is
   possible on this device at all.
5. Go back without allowing: **Kurulum izni verilmedi**, and **TEKRAR DENE** opens the setting
   again. Allow it and go back: Android's installer opens by itself and asks its own question.
6. Cancel in the installer: **Kurulum tamamlanmadı**, and the app and its data are as before.
   **TEKRAR DENE** shows **Denetleniyor** for a moment, then opens the installer again.
7. Confirm. The new version opens, or opens from the home screen:
   - still paired, with the same favorites, numbering and last channel;
   - no update screen.
8. Start once with the network off: no update screen, no error text, and playback of a cached
   channel is not held up.
9. Recovery, with the owner's help: while the update screen is up, have the release withdrawn
   (made a draft or deleted). Press Home and return to the app after 15 s: the app opens and
   plays. Do the same with **TEKRAR DENE** on a failure screen. With the network off,
   **TEKRAR DENE** must say **Sürüm bilgisi alınamadı** and keep the app closed.
10. Compare cold start to first frame with and without a newer release published
    (`docs/architecture.md` §8); the check must not delay the first frame.
