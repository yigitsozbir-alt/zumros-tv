# Running ZUMROS TV

Everyday tasks for the administrator once the service is deployed (`docs/deployment.md`).
Almost everything is done in the admin panel at `<server address>/sign-in`. The panel is in
Turkish, like the app; its pages and buttons are named here as it shows them. Security
background: `docs/security.md`.

## 1. Sources

Every account looks after its own, signed in on the web; the other accounts never see them.
The administrator can open them when needed (§2, **Hesabı aç**), and every access is written to
**İşlem geçmişi**.

| Task | On the web |
|---|---|
| Add a source | **Kaynaklarım → Kaynak ekle**: M3U/M3U8 address, or Xtream server, username and password. Add only sources you are authorized to use |
| Change its address or credentials | Open the source, edit, save. A field left empty keeps the stored value; the page never shows stored credentials back to the account itself |
| Pause it | Turn **Etkin** off. It stops on every device at its next check (start-up, resume, or **Tekrar kontrol et**); nothing else plays in its place |
| Make devices download it again | **Cihazlarda yenile** on the source (after the provider changed its channel list) |
| Check it is reachable | **Test et**. It runs from Cloudflare's network, not from home (`docs/backend.md` §6) |
| Delete it | **Sil**. Its favorites, numbers and order go with it, on the server and on the devices |
| Give an old shared source to one account (administrator) | **Kaynaklarım → Eski ortak kaynaklar**. Refused until every other account that uses it has a source of its own |

Devices check the catalog at start-up and when the app comes back to the screen. On a
device, **Tekrar kontrol et** (Ayarlar → Uygulama → **Kaynaklar ve hesap**) checks at once.

## 2. Users

There are two accounts so far: Yiğit (administrator) and Zümra (user).

| Task | How |
|---|---|
| Forgotten password | **Kullanıcılar → Parolayı sıfırla** for that user: the panel shows a one-time code and link (7 days). The user opens the link and chooses a new password. All of that user's devices are signed out when it is used. For an account that never set a password, the button is **Yeni davet** |
| Open an account | **Kullanıcılar → Hesabı aç**: its sources, devices, reports and the record of earlier accesses. Its sources can be added, edited, tested, reloaded and deleted there; **Kayıtlı bilgileri göster** on a source shows the stored address or credentials, at most 20 times an hour. Every one of these is written to **İşlem geçmişi** |
| Lock an account | **Kullanıcılar → Devre dışı bırak**. Every device of that user is signed out at once. **Etkinleştir** allows sign-in again |
| Sign out every device of a user | **Kullanıcılar → Oturumları kapat** |
| Sign a TV or phone in | The app shows a pairing code. Type it in **Cihazlar → TV eşleştir** and pick the account: the device opens by itself (§3). Nothing is typed on the device |
| Sign in a browser without a password | **Kullanıcılar → Giriş kodu** shows a code; on the sign-in page of that browser: **Kodla gir**. It works once, for 10 minutes. In your own browser use a private tab, or it takes the place of your own session |
| Sign in a debug build without typing a password | Debug builds keep a sign-in form. On a signed-in phone or TV: **Başka bir cihazda giriş yap** (Ayarlar → Uygulama → **Kaynaklar ve hesap**) shows a code; or in the panel, **Kullanıcılar → Giriş kodu**. On the form: **Başka cihazdan kod**. The code works once, for 10 minutes. The release build has no such form |

An administrator cannot disable or demote their own account. There is no public sign-up,
and at most ten accounts can exist (`MAX_USERS`).

## 3. Devices

**Cihazlar** lists every signed-in phone, TV and panel browser: its user, name, platform,
app version and last use.
- **TV eşleştir**, at the top of the page, signs in a device that shows a pairing code: type
  the code, pick the account, **TV’yi eşleştir**. The device opens within a few seconds. A
  code is valid for 15 minutes (`docs/brand.md` §3).
- **Oturumu iptal et** signs that device out at its next request; it deletes its copy of the
  account, the cached playlists and its lineup files, and shows a new pairing code (debug
  builds: the sign-in screen).
- Revoke at once a device that is lost, sold or given away.
- There is no device limit. The streaming provider's own limit on simultaneous streams
  still applies: two devices playing the same source at once may exceed it.
- A device unused for 180 days is signed out automatically.

## 4. Watching the service

- **Genel bakış:** accounts, devices, sources and recent activity.
- **Tanılama:** what devices reported: playback failures by kind (unreachable, missing,
  unsupported, protected, stalled), never addresses.
- **İşlem geçmişi:** sign-ins, failed sign-ins, codes, every administrative change, and every
  time another account was opened. **Erişilen hesap** narrows it to the accesses to one account.
- **Live logs:** `cd server && npx wrangler tail` shows requests and errors as they happen.

## 5. Backups

The database holds the accounts, devices, encrypted sources, synced favorites and the
audit trail. Three things can bring it back:

| What | When it is made | Good for |
|---|---|---|
| **A copy**: a database of its own in the same Cloudflare account, `<worker>-backup-<UTC date>-<time>-<code>` | By the deploy script, before every deploy that changes the server's code or its tables; and when you ask (below) | Going back to the state before a deploy |
| **Time Travel**, Cloudflare's own | Always, for every minute of the last 7 days on the Free plan | A mistake noticed within days. It overwrites the live database and needs a computer (below) |
| **The way back to older code** (`docs/deployment.md`, "Going back") | Whenever needed; it loses no data | A new version that misbehaves while the data is fine. Try this first |

### The copy before a deploy

`server/scripts/deploy.mjs` does this by itself, in this order, and stops at the first doubt:

1. It reads the live database twice, until both readings are the same: nobody wrote in between.
   It loads what it read in the build's memory and compares every table, row and index (their
   definitions without comments and spacing), and the number of rows that the live database itself
   counts.
2. It makes the copy, fills it, reads it back and compares it the same way. Only then does it
   mark the copy as whole; a copy without that mark is never restored.
3. It runs the waiting migrations on the data in memory, and checks references and integrity.
4. Only then does it migrate the live database, check that it has every table and index that the
   new code expects, and deploy the new code.

A build that runs again after a failure makes a new copy: the data may have changed since. Only
after a deploy that went live is the same code deployed again without one.

A stop in 1 to 3 leaves the live database and the running version exactly as they were. A stop
in 4 leaves the old code running on tables that it can work with, and names the copy. The build
log says what the copy holds, never a value from it:
`… holds a whole copy of …: 13 tables, 51 rows, sha256 407062fae943dd28.`

- **A copy without a deploy:** in Cloudflare, the Worker's **Settings → Build → Variables**: add
  `ZUMROS_BACKUP` = `1`, run the last build again (**Retry build**), read the copy's name in its
  log, and remove the variable.
- **Room:** a Free account holds 10 databases, and the script never deletes one. When there is no
  room, the deploy stops before it changes anything. The log names the older copies and says which
  were **not finished**: delete those first, then the oldest, under **Storage & databases → D1**.
  Never delete the live one, and keep at least the two newest whole copies.

### Restoring a copy

A restore makes a **new** database from a copy and moves the Worker to it. The copy and the
damaged database stay as they are, so a restore can itself be taken back. It also works when the
live database is gone altogether.

1. Find the copy: the build logs name them, and so does **Storage & databases → D1**.
2. Write the request, on a computer or by asking a Claude session for it:

   ```bash
   cd server && node scripts/restore.mjs <the copy's name>
   ```

   It writes `server/restore.json` and the new database's name in `server/wrangler.toml`.
3. Merge that change. The deploy makes the new database, compares it with the copy, brings an
   older copy's tables up to date, and moves the Worker. It is carried out once: later deploys
   leave the data alone. If it stops half-way, the Worker has not moved: ask again with the
   command that the log gives, which still names the database that was damaged.
4. Check: **İşlem geçmişi** shows "Veritabanı yedekten geri yüklendi"; **Kullanıcılar** and
   **Kaynaklarım** are right; each TV opens its channels.

To take it back, revert the change: the Worker returns to the database it had before.

| After a restore | |
|---|---|
| Devices signed in before the copy | Work on without signing in |
| Devices paired after the copy | Have to be paired again |
| Devices signed out, and accounts disabled, after the copy | Stay so. If the damaged database cannot be read any more, or has lost a device or an account of the copy, the log says that this is not known for certain: check **Cihazlar** and **Kullanıcılar** |
| Whatever else changed after the copy: a source added or deleted, a friend removed, a password changed, favorites | Is as it was in the copy, and has to be done again. An **old password works again** until it is changed |
| Invites, reset links and codes that were waiting | Are void; make new ones |
| `PEPPER` and `SOURCE_KEY` | Must be the ones the copy was made with. They are not in it, and Cloudflare never shows them again |

### Time Travel

From a computer, signed in to Cloudflare. The build log of a deploy with migrations holds the
bookmark of the minute before them.

```bash
cd server
npx wrangler d1 time-travel info <database>                       # the present bookmark: note it
npx wrangler d1 time-travel restore <database> --bookmark=<…>     # or --timestamp=<ISO time>
```

It overwrites the database, and the bookmark it prints undoes it. Then move the numbers by which
devices notice a change past the ones they have seen; a restore from a copy does this by itself:

```bash
npx wrangler d1 execute <database> --remote --command "UPDATE meta SET value = unixepoch() WHERE key = 'catalog_rev'; UPDATE documents SET rev = unixepoch()"
```

### The rehearsal

`tools/rehearsal/rehearse.mjs` goes through all of this with the real scripts, the real Worker
and D1's own engine, on made-up data, in CI on every push. The run of 2026-12-30, from the version
that is live (`192d87f`) to this one: **162 checks, none failed, 156 seconds;** Time Travel skipped.

| Rehearsed | Result |
|---|---|
| The live version, set up by its own deploy script, with two accounts, four shared sources, settings, channel orders, 5,000 channel numbers for each, history and two paired devices | 13 tables, 51 rows |
| A copy that is only half filled | The deploy stops; the live database is unchanged, the live version answers as before. The next build names the unfinished copy and makes its own |
| Copy, then migrations `0003` to `0005` | The copy equals the original in every table, row and index. Every row from before is unchanged in every column it had |
| The deploy fails right after the migrations | The live version works on the new tables: both devices get exactly the same answers, a source can be added and deleted |
| The new version | Both devices get exactly what they got before; nobody has to sign in again |
| Back to the older code, on data the new version changed | Its own 139 tests pass; both accounts keep their sources, settings, devices and history; a TV can be paired |
| Forward again | Sources and Watch Party work |
| An accident: every source deleted, one table dropped | Restored from the copy: both devices have everything back without signing in, what was signed out stays out, the damaged database and the copy are unchanged, the next deploy restores nothing again. All 18 tables and every index are the same as the copy's, row by row, but for the six tables the restore changes on purpose, each only as it should |
| The live database deleted; the oldest copy, from before the migrations | Restored and migrated: the state of the first day |

**Not shown by it:** Cloudflare itself. How long reading and filling a real database takes, the
permissions of the build, Time Travel, and whether Cloudflare accepts the way back past a deployed
Durable Object class are unproven until `docs/deployment.md`, "Rehearsing on Cloudflare", has been run.

## 6. Secrets

| Secret | If it is lost | If it leaks |
|---|---|---|
| `PEPPER` | Every password stops working. Follow "Replacing PEPPER" while a panel session is still open; otherwise see "Locked out" | Alone it is not enough to sign in. Replace it, as below |
| `SOURCE_KEY` | Stored sources cannot be read: the catalog fails for every device until they are deleted and added again | Together with a database copy it reveals the source credentials: change them at the provider, then replace the key, as below |
| `BOOTSTRAP_TOKEN` | Not needed after setup | Delete it: `npx wrangler secret delete BOOTSTRAP_TOKEN`. It works only while no account exists |

**Replacing `PEPPER`.** Device sessions do not depend on it; passwords and codes do.
1. Sign in to the panel (the session lasts 12 hours).
2. `npx wrangler secret put PEPPER` with a new value; save it in the password manager.
3. In **Kullanıcılar**, create a reset link for **both** users before using either: using one
   signs out that user's devices, including this panel session.
4. Each user opens their link and chooses a password; then signs in again everywhere.

**Replacing `SOURCE_KEY`.** Stored sources cannot be re-encrypted in place.
1. Have every source's address or credentials at hand: from the provider, or from
   **Kayıtlı bilgileri göster** in each account while the old key still works.
2. Delete every source in the panel.
3. `npx wrangler secret put SOURCE_KEY` with a new value; save it in the password manager.
4. Add the sources again. Favorites, numbers and order of the old sources are not carried
   over.

**Locked out of the panel** (password forgotten, or `PEPPER` lost with no session open):
there is no back door by design. With access to the Cloudflare account, make a copy
first (§5), then ask a developer to reset the administrator's password verifier
in D1. This is a manual, destructive operation; do not do it without a backup.

## 7. Troubleshooting sign-in

The app and the panel are in Turkish. The release build pairs with a code and has
no password form, so its only sign-in messages are the last four.

| The app says | Cause | What to do |
|---|---|---|
| Giriş kabul edilmedi. Kontrol edip tekrar dene. | Wrong username or password (debug builds' form) | Try again; or **Kullanıcılar → Parolayı sıfırla** |
| Çok fazla deneme… | Rate limit after repeated failures | Wait 15 minutes |
| Sunucuya ulaşılamadı. Bağlantıyı kontrol edip tekrar dene. | No network, wrong server address, or the Worker is down | Check the network; open `<server address>/api/v1/health` in a browser |
| Bu TV'nin erişimi kaldırıldı… / Bu cihazın oturumu kapatıldı… | The device was revoked, the account disabled, or the password reset | Approve the new code in **Cihazlar → TV eşleştir**; check **Cihazlar** and **Kullanıcılar** |
| Bu hesap devre dışı. Yöneticiye sor. | Disabled in **Kullanıcılar** | **Etkinleştir** |
| Henüz kaynak yok | This account has no enabled source of its own | Add one on the web (**Kaynaklarım**), signed in as that account, then **Tekrar kontrol et** on the device |

## 8. Troubleshooting playback

The app never switches to another channel by itself. When a channel fails, it retries the
same channel, then tries that channel's own other addresses (Xtream's other format, and
backups the user linked in the channel's options), then shows an error with **Tekrar dene**
(retry) and **Kanal listesi** (the channel list), under the title "Bu kanal şu anda
açılamadı".

| What you see | Likely cause | What to do |
|---|---|---|
| Bu kanala ulaşılamıyor. Bağlantıyı kontrol et. | The TV's network, or the provider is down | Check Wi-Fi; does another channel of the same source play? Run **Test et** in the panel |
| Bu kanal şu anda kullanılamıyor. | The provider no longer has this stream (HTTP 404) | **Cihazlarda yenile** for the source in the panel; the channel may have moved |
| Bu yayın sona erdi. | A live stream stopped; the app already reconnected several times | **Tekrar dene** later |
| Sunucu bu kanalı reddetti… | The provider refused the stream: subscription, sign-in or location | Check the subscription with the provider |
| Sunucu meşgul. Birazdan tekrar dene. | The provider is overloaded or limiting connections | **Tekrar dene** in a moment |
| Bu yayının biçimi desteklenmiyor. | DASH, RTSP, RTMP or UDP stream | Not supported (decision 7 in `CLAUDE.md`). Ask the provider for HLS or MPEG-TS |
| Bu kanal kopya korumalı (DRM)… | Protected content | Not supported |
| Buffering often; "Bağlantı dengesiz…" or "Bu kanalla bağlantı sürekli kopuyor." | Network too slow or unreliable for the stream's bitrate | Move closer to the router or use Ethernet; link a backup address in the channel's options |
| Plays on one device but not on two at once | The provider's connection limit | Watch on one device at a time, or ask the provider for more connections |
| The whole source fails on every device | Expired subscription, changed credentials, or a provider block | **Test et** in the panel; update the credentials |
| Ses devam ederken görüntü durdu. | A decoder or stream problem; the app reloads the stream first | If it repeats, note the channel and time; check **Tanılama** |

Before deciding a source is broken, try the same address in another player on the same
network. For a closer look, a debug build shows a metrics overlay (decoder, resolution,
rebuffers) and logs to Logcat: `adb logcat -s ZumrosMetrics ZumrosDevice`.
