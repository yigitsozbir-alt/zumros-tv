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
never publishes an installable release.

1. Merge reviewed code into the default branch and wait for all required CI checks.
2. Update `versionCode` (always higher than every version already installed) and
   `versionName` in `app/build.gradle.kts`. The release tag must be exactly
   `v` followed by `versionName`, for example `v0.2.0`.
3. Create and push that tag on a commit contained in the default branch.
4. In **Actions → Publish ZUMROS TV release → Run workflow**, enter the tag and release
   notes. The workflow refuses an unsigned APK, a tag outside the default branch, a tag
   whose version differs from Gradle, or an already-published release.
5. The workflow runs unit tests and lint, builds the release APK with the existing signing
   key, verifies the APK signature, and publishes `app-release.apk` plus `update.json`.
   `tools/release/update-manifest.sh` writes the manifest from what the build tools report
   about that APK (`aapt2 dump badging`, `apksigner verify --print-certs`): its version, its
   SHA-256 and its one signing certificate. A tag that is not the APK's version is refused.

The release workflow does not deploy the backend or silently install the APK. The release
build checks the manifest and release tag, downloads the APK into the app's private cache,
checks its SHA-256, package ID, version and current signing certificate against the installed
app, then opens Android's package installer through a narrowly scoped FileProvider URI.
The app checks the GitHub latest release on launch (release builds only). If a newer version
is published, it offers an update; the viewer chooses whether to download it. If Android's
"Install unknown apps" permission is not enabled for ZUMROS TV, the app opens that system
setting after the viewer chooses to update. Android always asks for the final install
confirmation. No update is installed silently, and a failed verification leaves the current
installation untouched.

The manifest now carries both the APK SHA-256 and the release signing certificate SHA-256.
The updater rejects older/equal versions, a manifest/tag mismatch, unexpected GitHub asset
URLs, a different package ID, a version mismatch, a checksum mismatch, or any signer that
does not match the installed APK. It never accepts a certificate fingerprint supplied by a
downloaded APK alone.

### What is tested, and what is not

- The rules are plain Kotlin in `core/update` and tested on the JVM: which release and
  manifest are accepted (`UpdateFeedTest`), which downloaded file may go to the installer
  (`UpdateVerifierTest`), and the bounded downloads (`UpdateDownloaderTest`).
- `tools/release/update-manifest-test.sh` runs the manifest script on stand-in files; what
  it prints is `app/src/test/resources/update/update.json`, the fixture `UpdateFeedTest`
  reads. The workflow that writes the manifest and the app that reads it share that file.
- On the emulator (`OtaPackageFactsTest`): how the system describes the installed app and a
  package file, and that a file outside the update directory is never handed to the installer.
- Not tested anywhere: the publishing workflow itself (it has never run), a real download
  from a real release, the "install unknown apps" setting and the system installer on the
  Mi Stick, and the update dialog with the remote. No release has been published.

### On the Mi Stick: to do, nothing here has been done

Needs a published release with a higher `versionCode` than the installed app, which is the
owner's decision. Drive every step with the remote.

1. Install the first build that has the updater by hand, as before. Note its version.
2. Start the app with a newer release published. The dialog appears over the picture, the
   picture keeps playing behind it, the D-pad reaches both buttons and Back closes it.
3. **Daha sonra**: the app plays on; the dialog returns at the next start, not sooner.
4. **İndir ve yükle**, the first time: the system's "install unknown apps" screen for
   ZUMROS TV opens. If this stick has no such screen, the app says
   "Android kurulum ekranı açılamadı" and nothing else happens: record that, it decides
   whether updating from inside the app is possible on this device at all.
5. Allow it and go back: the system installer opens by itself and asks its own question.
6. Confirm. The app comes back as the new version, still paired, with the same favorites,
   numbering and last channel, and shows no dialog at the next start.
7. Start once with the network off: no dialog, no error text, and playback of a cached
   channel is not held up.
8. Compare cold start to first frame with and without a newer release published
   (`docs/architecture.md` §8); the check must not delay the first frame.

