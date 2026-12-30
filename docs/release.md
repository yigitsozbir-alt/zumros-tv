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
| `zumros-tv-release-unsigned` | `app-release-unsigned.apk`, `app-release.aab`, `mapping.txt`, none of them signed | Shows that the release builds without the key; the R8 mapping reads a release stack trace. No device installs an unsigned APK |
| `zumros-tv-admin-web` | the built panel (`admin/dist`) | What the Worker serves; built again by `docs/deployment.md` §4 |
| `zumros-tv-worker-bundle` | the Worker as `wrangler deploy` would upload it, with the migrations | A check that the backend builds; deploy from source as in `docs/deployment.md` |

The run summary lists each APK and bundle with its SHA-256.

**No CI job holds the release key.** The Android workflow builds the release unsigned, and
checks on every run that no release signing variable reached its job and that `apksigner`
finds no signature on the release APK. Its **Signing rehearsal** job then signs that APK as
the publishing workflow's signing step does (`tools/release/sign-release.sh`), with a key it
makes for itself and deletes with what it signed, and verifies the result with the publishing
workflow's own checks (`verify-release.sh`) against that throwaway key's certificate. A signed
release comes only from the Publish ZUMROS TV release workflow (§8), whose signing step alone
receives the release key (§3).

The release build uses the server address from the repository variable
`ZUMROS_API_BASE_URL` (`docs/deployment.md` §7). Without it, the app asks for the address on
its sign-in screen.

## 2. The signing key

Android installs an update only if it is signed with the same key as the installed app, and
the app itself offers only a release signed with its own key (§8). The release key exists: it
was made once, on 2026-12-10, on a GitHub runner by the former Release key workflow, as a
PKCS12 keystore that holds this one key, whose key password is the store password. Its
certificate (CN=ZUMROS TV, RSA 4096) is pinned by its SHA-256 in
`tools/release/release-certificate.sha256`, and the publishing workflow refuses an APK signed
with any other.

The owner keeps the keystore (`zumros-release.jks`), its base64 copy
(`zumros-release.jks.base64.txt`) and the password in their password manager and one other
place. **If the key is lost, no update can be installed over the app:** it has to be
uninstalled first, which deletes what it keeps on the device (the account then syncs back
after pairing). Never commit the key, attach it to an issue or send it in a chat.

**The Release key workflow was removed on 2026-12-16.** To refuse making a second key, it was
handed the existing key's secret, and it gave the key it made out as an artifact that anyone
could download while the repository is public. A key is made once; no workflow makes one any
more.

**A new key** is only for a key that was lost or shown to anyone. Every installed copy has to
be uninstalled before a build signed with it can be installed, as the app never offers it as
an update. Its certificate's SHA-256 replaces the pinned one in a reviewed commit, and its
secrets replace those of the release environment (§3). It needs a computer with a JDK:
`keytool -genkeypair -storetype PKCS12 -keystore zumros-release.jks -keyalg RSA -keysize 4096
-validity 10000 -dname "CN=ZUMROS TV"` makes a keystore of one key whose key password is the
store password, as the signing step expects.

## 3. The release environment (once)

The release key reaches one step of one job: **Sign the release**, in the Publish ZUMROS TV
release workflow (§8), the only job bound to the GitHub environment `release`.
`tools/release/key-scope.sh` holds every workflow to that on every push (§8, "What keeps the
key in its step"). The owner sets the environment up once, in a browser signed in to GitHub:

1. **Settings → Environments → New environment**, named `release`.
2. **Deployment branches and tags → Selected branches and tags → Add deployment branch or tag
   rule**: the default branch's name, and nothing else. A run started from any other branch
   gets no secret of the environment.
3. **Required reviewers**: the owner. Every release run then waits before its signing job
   until the owner approves it on the run's page. Leave **Prevent self-review** off: the owner
   approves their own runs, which that option forbids.
4. **Environment secrets → Add environment secret**:

   | Secret | Value |
   |---|---|
   | `RELEASE_KEYSTORE_BASE64` | All of `zumros-release.jks.base64.txt` (§2) |
   | `RELEASE_STORE_PASSWORD` | The keystore's password |

5. Only once a release run has signed with them and passed its checks (§8), delete the four
   old repository secrets in **Settings → Secrets and variables → Actions → Repository
   secrets**: `ZUMROS_RELEASE_KEYSTORE_BASE64`, `ZUMROS_RELEASE_STORE_PASSWORD`,
   `ZUMROS_RELEASE_KEY_ALIAS` and `ZUMROS_RELEASE_KEY_PASSWORD`. A repository secret reaches
   every workflow of every branch, and older branches' Android workflow still names these.
   But GitHub never shows a secret again: while the saved copy of the keystore (§2) is not
   confirmed, these secrets may be the only copy of the key, and deleting them deletes it.

If a release run comes first, GitHub makes the environment itself, with no rule and no
secret; the run then stops in its signing step ("The release environment holds no release
key"), and the owner adds the rules and secrets above to that environment.

Also recommended, in the repository's settings:

- **Actions → General → Workflow permissions**: **Read repository contents and packages
  permissions**, with **Allow GitHub Actions to create and approve pull requests** off. Every
  workflow here names its token's permissions; this covers one that would not.
- **Rules → Rulesets → New tag ruleset** for `refs/tags/v*`, restricting updates and
  deletions, so that the tag of a published version cannot be moved.
- Never re-run the release workflow with debug logging.

None of these settings can be read from the cloud sessions that wrote this (GitHub's API for
them is not reachable there): whether they are set is for the owner to check.

**Signing on your own computer instead** (JDK 21, Android SDK with platform 37.2), for a build
installed by hand; a release that the app offers as an update comes only from §8:

```bash
export ZUMROS_RELEASE_KEYSTORE=/path/to/zumros-release.jks
export ZUMROS_RELEASE_STORE_PASSWORD=…  ZUMROS_RELEASE_KEY_ALIAS=…  ZUMROS_RELEASE_KEY_PASSWORD=…
./gradlew assembleRelease bundleRelease -Pzumros.apiBaseUrl=https://…
```

The alias is the name of the keystore's one entry (`keytool -list -keystore
zumros-release.jks`), and the key password is the store password. Check the signature before
installing: `$ANDROID_HOME/build-tools/<version>/apksigner verify --print-certs
app-release.apk`, and compare the certificate's SHA-256 with
`tools/release/release-certificate.sha256`.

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
1. In the phone's browser, download `app-release.apk` from the repository's latest release
   (§8), or the artifact `zumros-tv-debug-apk` from a CI run's page for testing (a zip:
   open it).
2. Upload the APK to Google Drive.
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

1. All checks are green on the pull request: Android (unit tests, lint, debug and unsigned
   release builds, the signing rehearsal, emulator tests), Backend, web and integration
   (backend tests, panel tests and build, end-to-end, live scenario, Worker bundle, secret
   scan and the release key's reach), and, when the updater changed, its checks on Android 9
   to 13.
2. The pull request is reviewed and merged by the owner. Nothing is merged into the default
   branch before that.
3. Raise `versionCode` (and `versionName`) in `app/build.gradle.kts` for every APK that
   will be installed over an older one.
4. Deploy the backend and panel from the merged code (`docs/deployment.md` §9).
5. The release environment is set up (§3). Publish with §8, then download `app-release.apk`
   from the published release and check its SHA-256 against the `APK SHA-256` line of the
   release's notes.
6. Install on the TV and a phone; go through `docs/testing.md` §8.
7. Record the device measurements in `docs/architecture.md` §8.

## 8. Publishing a version for OTA

The **Publish ZUMROS TV release** workflow (`.github/workflows/publish-release.yml`) publishes a
signed APK, its `update.json` manifest and the manifest's signature, `update.json.sig`, as the
assets of a GitHub release. Only a person starts it: pushing code, merging a PR or pushing a
tag never publishes anything. It published v0.2.0 on 2026-12-24.

1. Merge reviewed code into the default branch and wait for all required CI checks.
2. Update `versionCode` (always higher than every version already published or tagged) and
   `versionName` in `app/build.gradle.kts`. The release tag must be exactly `v` followed by
   `versionName`, for example `v0.2.0`.
3. Create and push that tag on a commit contained in the default branch.
4. In **Actions → Publish ZUMROS TV release → Run workflow**, from the default branch, enter
   the tag and the release notes. When the run asks, approve its signing job on the run's page
   (§3).

**Four jobs, each with no more than it needs.** The workflow's token may do nothing that a job
does not name.

| Job | Its token | The release key | What it does |
|---|---|---|---|
| `prepare` | reads | no | Checks the tag and the versions published before; runs the release scripts' tests and the key's reach |
| `build` | reads | no | Tests the tagged commit and builds its release APK, unsigned |
| `sign` | reads | in one step | Signs the APK and its manifest; the only job bound to the `release` environment |
| `publish` | writes the repository's contents | no | Verifies the signed files, makes the draft, checks it, publishes it |

The build's own code and its dependencies never run beside the key: Gradle runs in `build`,
which has no secret, and the signing job runs no Gradle and no action but checkout and the
artifact ones.

**What it checks, in this order.** Any failure stops the run before anything is public.

- `prepare`:
  - the run was started from the default branch;
  - the tag is a tag and not a branch of the same name, and its commit is on the default
    branch; it looks like `v1.2.3` and is `v` followed by the `versionName` of its own source
    (`source-version.sh`); GitHub's own tag points at that commit (`tag-commit.sh`, which
    follows an annotated tag to its commit);
  - the key's reach (`key-scope.sh`) and the release scripts' own tests (`key-scope-test.sh`,
    `update-manifest-test.sh`, `release-checks-test.sh`);
  - the `versionCode` of every version published before (`published-versions.sh`): every
    release that is not a draft, from its `update.json`, and every other `v*` tag, from its
    `app/build.gradle.kts`, as a release withdrawn while its tag stayed may be installed
    somewhere. A published release without a readable `update.json` stops the run, and so does
    a source `versionCode` that is not above them all (`check-newer.sh`).
- `build`: checks out the commit `prepare` read, and checks that the tag still points at it;
  then the unit tests, lint, and the release APK, built without any key. `apksigner` must find
  no signature on it. Its SHA-256 goes to the next job with the file.
- `sign`: the downloaded APK's SHA-256 is the built one. Then its one step with the key
  (`sign-release.sh`) signs it with APK Signature Scheme v2 alone, as the installed app is
  signed; reads the signed APK back with `apksigner` and `aapt2`; writes `update.json` from
  what they report (`update-manifest.sh`) and signs the manifest (`sign-manifest.sh`). The key
  is written into a directory only the runner's user can read, and removed whatever happens;
  the password reaches each tool through the environment, never on a command line. Before
  any file leaves the step, `check-no-key.sh` searches it, every entry of the APK included,
  for the keystore, its password and the private key in every form it could leak in (as they
  are, in base64 at any offset, PEM, UTF-16), and so it searches the step's own output before
  showing it. It prints counts only.
- `publish`, with no secret:
  - the APK is the one signed (its SHA-256); `apksigner` and `aapt2` read it again here;
  - the tag still points at the commit (`tag-commit.sh`);
  - no release of the tag exists, not even a draft (this job's token lists drafts), and the
    versions published before are read again;
  - `verify-release.sh`: the manifest is the one the APK gives, byte for byte; the package is
    `tv.zumros.app`; its one signing certificate is the pinned one
    (`release-certificate.sha256`); the manifest's signature verifies with that certificate's
    key; its `versionCode` is above every earlier one.
- The release is made as a **draft**, which only people with write access to the repository
  can see, on the tag, with `--verify-tag`, which never makes a tag, and with the commit built
  as its target. Its notes end with `Commit: <the commit>`, `APK SHA-256: <the APK's>` and
  this run's own line, `Workflow run: <run id>.<attempt>`.
- `publish-draft.sh` publishes it only when:
  - the draft is this run's (its line), names this commit and this APK, and targets this
    commit;
  - it holds exactly `app-release.apk`, `update.json` and `update.json.sig`, each the same
    bytes as the file checked;
  - just before publishing, the versions published meanwhile are read again, and the
    `versionCode` is still above them all; then the tag is read again, and still points at the
    commit.

  It then publishes the draft as the **latest** release and reads it back from GitHub's public
  addresses, as the app does. When another release stays the latest, or the files served are
  not these, it turns the release back into a draft, which the app takes for no release, and
  the run fails.

**A failed or cancelled run.** Once a run has tried to make its draft, a failure or a
cancellation deletes **only this run's own draft** (the one with its line), and only if it
never began to be published (`discard-draft.sh`; `publish-draft.sh` writes which release it
begins to publish before it asks GitHub). Anything else is left as it is, and the run fails
with an error that names it, for the owner to look at:

- a release of the tag that is published, or may have been, even for a moment;
- a draft of the tag that another run or a person made;
- this run's draft, when it could not be read or deleted: it would stop the next run of the
  tag.

An earlier draft of the tag stops a run before it makes its own, and is left for the owner.
The workflow never deletes a published release, and never makes, moves or deletes a tag.

**One run at a time.** Every run shares one concurrency group, and none cancels another: a
run started while one runs waits for it. GitHub keeps one waiting run; a third start replaces
the waiting one, which then ends as cancelled before it began.

**What keeps the key in its step.** `tools/release/key-scope.sh` reads every workflow and
refuses, naming the file and the line:

- `RELEASE_KEYSTORE_BASE64` or `RELEASE_STORE_PASSWORD` named anywhere but in the variables
  of the step named **Sign the release**, in the one job bound to the `release` environment,
  in `publish-release.yml`; the old `ZUMROS_RELEASE_*` names anywhere;
- every secret at once: `secrets[…]`, `toJSON(secrets)`, or a job's `secrets: inherit`;
- the `release` environment chosen with an expression, named outside `publish-release.yml`,
  or named by a second job;
- in the signing job: an action other than checkout and the artifact ones, a container or
  services, Gradle, a shell other than bash, tracing (`set -x` and the like), no permissions
  of its own, or a workflow that anything but a person starts (`workflow_dispatch` only);
- a workflow that does not set its token's permissions, or that grants `write-all` or any
  write but `publish`'s `contents: write`;
- a `pull_request_target` or `workflow_run` trigger, which give a workflow the default
  branch's secrets on events that others' code can cause;
- a release script that traces what it runs.

It reads the YAML strictly and refuses what it cannot read for certain (anchors, aliases,
tags, values over several lines). It runs on every push and pull request in the secret scan
(`backend-web.yml`), and in `prepare` before every release; `key-scope-test.sh` (43 checks)
shows that it refuses each of these on altered copies of the workflows, and accepts the
repository's own.

**Limits.** The tags that give the versions published before are those of `publish`'s
checkout: a release published meanwhile is read from GitHub just before publishing, a tag
pushed in the last minutes of a run is not. The workflow neither deploys the backend nor
installs anything.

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

A check reads `releases/latest`, then that release's `update.json` and `update.json.sig`, each
bounded to 256 KiB. Only the first is a request to GitHub's API, which answers at most 60
unauthenticated requests an hour from one address. An hour between checks while the app is open keeps two devices far
below that; the 15 s gap bounds the checks a viewer's own returns and a dropping network can
cause.

**The manifest is signed.** `update.json.sig` is the release key's signature over the line
`ZUMROS TV update manifest v1` and the manifest's bytes, written by the signing step
(`sign-manifest.sh`). The app verifies it with the public key of the installed app's own one
signing certificate before it reads anything the manifest says (`ManifestSignature`,
`UpdateFeed`). Whoever could change a release's files without the key, through a stolen
GitHub token or a mistake, could otherwise write a manifest naming any version and any APK:
the mandatory update screen would hold playback until the device refused that APK. Such a
manifest fails the signature, so nothing is offered. The APK itself is still verified on the
device as below. What the signature cannot tell is whether a genuine release was withdrawn
later: a copy of a genuine release served again would still verify (it would still have to
be newer than the installed app).

The answer is one of three, kept apart (`UpdateLookup`):

- **An update:** a release newer than the installed app, whose manifest the installed app's
  key signed, that passes every check below and names the installed app's own signing
  certificate.
- **Up to date:** no release (`404`, `410`), or one that offers nothing this app can install:
  no manifest or no signature (`404`), a signature that does not verify, a manifest that fails
  a check, a version that is not newer, or another signing certificate than the installed
  app's. A release signed with another key is never even offered: Android would refuse to
  install it over the app.
- **Unreachable:** no network, a refused or busy server, or an answer that is too long.
  GitHub's limits answer `403` or `429` (with `x-ratelimit-remaining: 0`, or `retry-after`):
  for the release, the manifest or the signature alike, that is unreachable, never up to date,
  which would lift a mandatory update (`UpdateRateLimitTest`). Only an answer from the release
  closes or opens the app: an unreachable check changes neither.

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
  and its data are as they were. The app stays closed: only an answer may open it, or the
  viewer once the same update failed again (below). A return to the app or the network coming
  back asks again, and an answer turns it back into the offer, or lets the app go.
- **A package that failed verification is not downloaded again** in that session: the same
  release would send the same file. The screen says nothing was installed and that, if no
  valid update is found, the app opens. A release that replaces the package (another
  SHA-256) is offered again. The next start of the app offers the release anew, and the
  package is downloaded once more only if the viewer presses **GÜNCELLE**.

**A device that cannot install.** Where the device has no screen for that setting, or no
installer, the screen says **Güncelleme bu cihazda kurulamıyor** and offers
**Şimdilik devam et** beside **TEKRAR DENE**. Going on opens the app without the update for
the rest of the session and deletes the downloaded package; a still newer release is offered,
and the next start asks again.

**The same failure again** (2026-12-16, at the owner's request: a viewer must never be held on
the update screen for ever). When the same update fails a second time in a session (the
download, Android's permission, the installer, or TEKRAR DENE unable to ask the release), the
screen offers **Şimdilik devam et** beside **TEKRAR DENE**, which keeps focus, and says under
the error that nothing is installed if the viewer goes on, and that the update is asked for
again in 6 hours or when the app opens anew (`update_postpone_note`).

- Going on opens the app as it is, installs nothing and deletes the update's files. The
  update is not offered for 6 hours (`POSTPONE_MS`), held in memory only: the first check
  after that, or the next start of the app, offers it again, with GÜNCELLE.
- A newer release is offered at once, and must itself fail twice before it can be put off.
- An update that comes back and fails once more in the same session may be put off again at
  once; a new session counts from one again.
- **Never after a failed verification:** a package that failed its checks is not offered
  again in that session (above), so TEKRAR DENE already opens the app without it, and
  **Şimdilik devam et** is never shown for it.

What it changes, for security: nothing the app checks. Going on installs nothing and hands
nothing to Android; every package is still verified in full before Android's installer, which
still asks the viewer, and a package signed by another key, or older, or unverified, is never
installed. What it changes, for the update policy: an update is mandatory for as long as it
can be installed. Where it keeps failing, the viewer may use the installed version for 6 hours
at a time, and the update comes back each time. Someone who could keep the device from
downloading the update could keep it on the installed version this way; without this, the
same failure would keep the viewer out of the app instead.

Apart from these two and a release that offers nothing this app can install, there is no way
past the update screen without installing.

**Never done:** installing without Android's own question, offering or handing over an equal
or older version, offering a release whose manifest the installed app's key did not sign,
handing Android a package that did not pass every check, reading or deleting any file outside
`cacheDir/updates`, deleting any of the viewer's data.

The manifest carries both the APK SHA-256 and the release signing certificate SHA-256.
Nothing is offered for older or equal versions, a manifest/tag mismatch, unexpected GitHub
asset URLs, a malformed manifest, or a certificate that is not the installed app's only
signing certificate. A downloaded file is refused for a different package ID, a version
mismatch, a checksum mismatch, or any signer that does not match both the manifest and the
installed app. A certificate fingerprint supplied by a downloaded APK alone is never accepted.

### What is tested, and what is not

- The rules are plain Kotlin in `core/update`, tested on the JVM:
  - `UpdateFeedTest` (49): which release and manifest are accepted; the manifest's signature
    checked before anything in it is read, and refused when missing, made by another key, over
    another manifest or for a changed one; a release signed with another key than the
    installed app's never offered; a missing file told apart from one that could not be
    fetched.
  - `ManifestSignatureTest` (10): the signature as the release workflow makes it, verified with
    the key of the certificate Android gives for the installed app.
  - `UpdateRateLimitTest` (4) and `UpdateDownloaderTest` (27): GitHub's `403` and `429` limit
    answers, with the headers and text GitHub documents for them, read as unreachable for the
    release, the manifest and the signature, never as up to date; bounded downloads, progress,
    cancellation.
  - `UpdateVerifierTest` (15): which downloaded file may go to the installer.
  - `UpdateDirectoryTest` (14): what is kept, what is deleted, and that nothing outside the
    directory is read or deleted.
  - `UpdateFlowTest` (67): when it checks, the block, each step, each failure, TEKRAR DENE
    asking the release first and each of its answers, every return to the update on screen,
    the 15 s gap and the network's check that waits for it, a refused package not downloaded
    again, the permission, the installer's answers, the device that cannot install, a
    withdrawn or replaced release; and putting an update off: only after the same failure
    again, never after a failed verification, nothing installed and the files deleted, back
    after 6 hours or at the next start and verified again before the installer, a newer
    release offered at once and put off only after failing twice itself.
- The app's side, on the JVM:
  - `MainViewModelTest`: 6 tests for the held playback.
  - `UpdateViewModelTest` (2): the screen's presses reach the flow, and closing the ViewModel
    stops a download.
  - `OpenFirstTest` (4): the first of Android's screens that opens.
  - `UpdateFormatTest` (3) and `UpdatePreviewTest` (3).
- `tools/release/update-manifest-test.sh` runs the manifest script on stand-in files; what
  it prints is `app/src/test/resources/update/update.json`, the fixture `UpdateFeedTest`
  reads. `update.json.sig` beside it was made by `sign-manifest.sh` with a test key since
  thrown away; its certificate, `test-release.crt`, stays. The workflow that writes and signs
  the manifest and the app that reads it share those files.
- `tools/release/release-checks-test.sh` (160 checks) runs the workflow's other scripts against
  a stand-in for GitHub, a throwaway git repository, and a key made for the run and thrown
  away with it:
  - the tag against its source, and GitHub's own tag, moved, deleted or annotated;
  - the versions published before, every page of releases, and a `versionCode` that is equal
    or lower;
  - the pinned certificate, the manifest's signature, and the signing step itself: what it
    hands on, no password on a command line, no key in its files or its output, nothing left
    behind, and nothing handed on after any failure;
  - `check-no-key.sh` finding the key in every form it looks for;
  - the draft's notes, target and files; publishing it as the latest; the tag and the versions
    read again just before publishing; making it a draft again when its public files differ;
  - deleting a failed run's own draft and nothing else, and failing, naming what was left.
- `tools/release/key-scope-test.sh` (43 checks): `key-scope.sh` refuses each way the key could
  reach another step, and accepts the repository's workflows as they are.
- These script tests run on every push and pull request, in the secret-scan job, and again in
  the publishing workflow before it builds.
- The Android workflow's **Signing rehearsal** runs `sign-release.sh` on the real unsigned
  release APK with the real `apksigner` and `aapt2`, with a throwaway key, and passes its
  output through `verify-release.sh`, on every push and pull request.
- On the TV emulator, with the D-pad:
  - `UpdateScreenTest` (18): GÜNCELLE focused at first, the two versions, the percent, bar and
    amount while the button keeps focus, each step's text, **Denetleniyor** while TEKRAR DENE
    asks the release, each failure with TEKRAR DENE focused, **Sürüm bilgisi alınamadı**,
    **Şimdilik devam et** where the device cannot install and after the same failure again
    (with the note on how long), never after a package that failed its checks, an app below
    that gets no focus, key or reading, focus back where it was when the update lifts, and Back.
  - `FocusVisualTest`: 2 cases for the large button.
  - `OtaPackageFactsTest` (10): how the system describes the installed app and a package file,
    a package signed with the app's key passing every check against an older installation,
    the installed app's certificate giving the key its manifests are verified with, a manifest
    signed as the workflow signs it verified, that only a file in the update directory gets an
    installer request, the order of the setting's requests, and that a copy of the installed
    package never passes as an update.
- **Android 9 to 13**: `.github/workflows/ota-compat.yml` runs `OtaPackageFactsTest` on phone
  emulators of API 28, 29, 30, 31, 32 and 33, one job each, when the updater changes. Its first
  run showed that Android 9 and 10 read no signer from a package file unless
  `GET_SIGNATURES` is asked for too, which made every update fail closed there; fixed the same
  day, and every version passed on 2026-12-16. That is the evidence for Android 9 to 11 (and
  12, 13): emulators, not devices.
- The UI showcase's shots 53 to 58 show the screen from the debug build's preview, not from a
  real release.
- Not tested anywhere:
  - the release environment's rules, which cannot be read from the cloud sessions (the workflow
    itself published v0.2.0; its scripts are tested against a stand-in);
  - a real download from a real release;
  - Android's "install unknown apps" setting and its installer: no test opens them;
  - an update over an installed app and its data;
  - anything on a real phone, and anything on the Mi Stick.

  v0.2.0 is published (2026-12-24), the first release.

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
10. Putting it off: go back from Android's permission without allowing it twice (or press
    **TEKRAR DENE** twice with the network off). The second time, **Şimdilik devam et** stands
    beside **TEKRAR DENE**, which keeps focus, with the note on 6 hours under the error. Going
    on opens the app and plays, and nothing is installed. Close the app fully and open it
    again: the update screen is back, with **GÜNCELLE**.
11. Compare cold start to first frame with and without a newer release published
    (`docs/architecture.md` §8); the check must not delay the first frame.
