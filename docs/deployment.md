# Deploying ZUMROS TV

How the owner puts the backend and the admin panel online, creates the two accounts, adds
sources and points the app at the server. Everything here is done by the owner, with the
owner's own Cloudflare account. This repository contains no account or secret. Since
2026-12-10 it contains the owner's server address, at his choice: CI builds it into the app
(`.github/workflows/android.yml`; a repository variable `ZUMROS_API_BASE_URL` overrides it).
The owner deployed with Cloudflare's Git build on 2026-12-10.

Why Cloudflare and not Firebase: `docs/backend.md` §1. **There is nothing to configure in
Firebase**: the project does not use it.

Time needed: about 30 minutes. Cost: the Cloudflare Workers Free plan; no billing account is
needed. Check the plan's current limits on the day (`docs/backend.md` §1).

## Without a computer of your own: Cloudflare's Git build

Cloudflare can build and deploy straight from this GitHub repository. Nothing is typed in a
terminal and no API token is made by hand. In the Cloudflare dashboard:

1. **Workers & Pages → Create → Import a repository**, sign in with GitHub and pick
   `zumros-tv`. Keep the project name **`zumros-tv`** (it must match `wrangler.toml`).
2. Fill in:

   | Field | Value |
   |---|---|
   | Build command | `cd admin && npm ci && npm run build && cd ../server && npm ci` |
   | Deploy command | `cd server && npm run deploy` |
   | Root directory (under Advanced settings, if shown) | leave empty, the repository root |
   | Production branch | the repository's default branch |

3. Turn **Enable Preview builds off**. Otherwise every other branch gets an untested
   preview Worker.
4. Press **Deploy**. `npm run deploy` (`server/scripts/deploy.mjs`, Node 22.13 or newer) then:
   - copies the database, once there is one and the server's code or its migrations have changed;
     compares the copy row by row and tries the migrations on it; any doubt ends the deploy with
     the live version and its data untouched (`docs/operations.md` §5);
   - applies the new database migrations: they only add to it, so the running version keeps
     working meanwhile;
   - deploys the Worker, which creates the D1 database `zumros-tv` the first time;
   - creates `PEPPER` and `SOURCE_KEY` from 32 random bytes each, only if they don't exist
     yet. It writes them straight to the Worker's secrets and never prints them. An existing
     key is never replaced;
   - applies the database migrations, the first time.
5. When the build has finished, open the Worker's page: its `workers.dev` address is **your
   server address**. `<server address>/api/v1/health` must show `{"ok":true,…}`.
6. In the Worker's **Settings → Variables and Secrets → Add**, add a variable of type
   **Secret** named `BOOTSTRAP_TOKEN`, with a value of at least 32 characters from your
   password manager. Then continue with §5, and delete `BOOTSTRAP_TOKEN` in the same place
   when §5 is done.

From then on every merge into the production branch deploys again by itself: the keys are
kept, and only new migrations are applied, after a copy and before the new code goes live. The
build's log ends with an error when the deploy stopped; it then says whether anything changed.

**The trade-off:** made this way, `PEPPER` and `SOURCE_KEY` exist only as Worker secrets,
with no copy anywhere, so you cannot write them down. They last as long as the Worker does.
**Never delete the Worker or these two secrets.** If they are lost anyway, every password
and every stored source has to be entered again (`docs/operations.md` §6). If you want a
copy in your password manager, use §2–§4 on a computer instead.

## 1. What you need

- A Cloudflare account (free). Sign up at cloudflare.com if you have none.
- A computer with git and **Node.js 22 or later**.
- This repository, on the branch you are deploying (after review: the default branch).
- A password manager, for two secrets you must never lose (§3).

## 2. Create the database

```bash
cd server
npm ci
npx wrangler login                    # opens the browser to authorize wrangler
npx wrangler d1 create zumros-tv      # creates the database
npm run db:migrate:remote             # creates the tables
```

`wrangler.toml` holds no `database_id`: wrangler finds the database by its name,
`zumros-tv`. (Skip `d1 create` and the first deploy creates the database; then run the
migration after §4.)

## 3. Create the secrets

Generate three random values on your own computer:

```bash
node -e "console.log(require('crypto').randomBytes(32).toString('base64'))"     # PEPPER
node -e "console.log(require('crypto').randomBytes(32).toString('base64'))"     # SOURCE_KEY (a different value)
node -e "console.log(require('crypto').randomBytes(24).toString('base64url'))"  # BOOTSTRAP_TOKEN
```

**Save `PEPPER` and `SOURCE_KEY` in your password manager now.** Losing `PEPPER` makes every
password stop working; losing `SOURCE_KEY` makes every stored source unreadable
(`docs/operations.md` §6). `BOOTSTRAP_TOKEN` is used once and then deleted.

Store them in the Worker (wrangler asks for each value; paste it, nothing is echoed):

```bash
npx wrangler secret put PEPPER
npx wrangler secret put SOURCE_KEY
npx wrangler secret put BOOTSTRAP_TOKEN
```

If wrangler says the Worker does not exist yet, let it create it, or do §4 first and come
back. Never put these values in `wrangler.toml`, in git, in a chat or in an issue.

## 4. Build the admin panel and deploy

The Worker serves the panel from `admin/dist`, so build it first:

```bash
cd ../admin
npm ci
npm run build                         # writes admin/dist
cd ../server
npx wrangler deploy                   # prints the Worker's address
```

The address `wrangler deploy` prints (on `workers.dev`, or a custom domain you add in the
Cloudflare dashboard under the Worker's Settings → Domains & Routes) is **your server
address**. It must be `https`. Check it: opening `<server address>/api/v1/health` shows
`{"ok":true,…}`.

## 5. Create the two accounts

**Yiğit, the administrator:**
1. Open `<server address>/setup` in a browser.
2. Enter the `BOOTSTRAP_TOKEN`, the username `yigit`, the display name and a long, unique
   password (at least 10 characters). The page derives a key from the password in the
   browser; the password itself is never sent.
3. Delete the bootstrap token, so setup can never run again:
   ```bash
   npx wrangler secret delete BOOTSTRAP_TOKEN
   ```

**Zümra, the user:**
1. Sign in to the panel at `<server address>/sign-in` as `yigit`.
2. **Kullanıcılar → Kullanıcı oluştur**: username `zumra`, display name, role **Kullanıcı**.
3. The panel shows an invite link once (valid 7 days). Give it to Zümra privately, in
   person or through a private message, never in a public place.
4. Zümra opens the link, chooses her own password, and can then sign in on her phone and TV.
   Nobody else ever sees her password.

The server allows at most ten accounts (`MAX_USERS` in `wrangler.toml`). Public
registration does not exist.

## 6. Add the sources

Every account adds its own, signed in on the web: **Kaynaklarım → Kaynak ekle**. Add only
sources you are authorized to use.
- **M3U / M3U8:** a name and the playlist address.
- **Xtream Codes:** a name, the server address, the username and the password (live TV only).

No other account sees or gets it; the administrator can open it from **Kullanıcılar → Hesabı
aç**, which is recorded. A source from before 2026-12-26 that several accounts still use is
given to one of them in the panel, once the others have their own. **Test et** asks the server to reach the source once (`docs/backend.md` §6); some
providers block data-centre addresses, so a failed test does not always mean the source
fails at home. Devices pick up changes the next time they start, resume or press **Tekrar
kontrol et**.

## 7. Point the app at the server

The app is built with the server address, so users never type it:
- **CI builds:** in GitHub, the repository's **Settings → Secrets and variables → Actions →
  Variables**, add `ZUMROS_API_BASE_URL` with the server address (`https://…`, no trailing
  slash). The next Android CI run builds APKs that use it. It is not a secret.
- **Local builds:** `./gradlew assembleRelease -Pzumros.apiBaseUrl=https://…`.
- A build without an address shows a Server address field on the sign-in screen.

Release builds refuse an `http` address. Then build, sign and install: `docs/release.md`.

## 8. Check the deployment

- [ ] `<server address>/api/v1/health` answers `{"ok":true,…}`.
- [ ] `/setup` says setup is not enabled (the bootstrap token is deleted).
- [ ] Yiğit and Zümra can both sign in on the web; Zümra sees **Kaynaklarım** and **Watch
  Party**, and no page of the administrator's.
- [ ] A source that an account adds appears on that account's devices and nowhere else.
- [ ] Turning it off stops it on those devices at their next check.
- [ ] Revoking a device in **Cihazlar** (**Oturumu iptal et**) signs it out at its next request.

## 9. Updating

```bash
git pull
cd admin && npm ci && npm run build
cd ../server && npm ci && npm run deploy
```

With Cloudflare's Git build, merging into the production branch does all of this by itself.
Migrations are applied in order and only once. `npm run deploy` copies the database first;
`db:migrate:remote` and `wrangler deploy` by themselves do not. Deploy reviewed code from the
default branch only. CI's **Backend, web and integration** workflow builds the same bundle without
deploying (`zumros-tv-worker-bundle` artifact) as a check.

The rehearsal in CI describes one step: from the commit in `tools/rehearsal/live-version` to this
version. With the next migration, write the commit that is live then into that file and describe
the new step in `rehearse.mjs`.

### Going back

**Older code on the present database.** Loses no data, and is the first thing to try when a new
version misbehaves:

```bash
git switch --create go-back origin/<default branch>
tools/rehearsal/way-back.sh <the commit that worked>
git commit && git push        # then a pull request; merging it deploys
```

The script puts the older server and panel back and keeps the migrations, `wrangler.toml` and the
deploy script. It also keeps an empty class for each Durable Object that is deployed (`RoomObject`,
`InboxObject`): Cloudflare documents that a version without a deployed class is refused, and that
`wrangler rollback` does not go back past a deploy that added one. To go forward again, revert the
commit.

The older code finds everything it knows. Watch Party is not there, and rooms, friends and owners
wait in the database until the new code is back. Its administrator page lists every source by name
and host again, other people's included.

**Older data.** `docs/operations.md` §5.

**The app.** An installed app cannot go back to an older version: Android refuses it. A bad release
is answered with a newer one.

| Who meets whom | |
|---|---|
| The released app (0.2.0) and the new server | Works: that release's own client code passes its scenario (`tools/rehearsal/apps.sh`) |
| The new app and the older server | Works, without Watch Party: the older server's own scenario passes |
| The older code on the new tables | Works, both in the minutes between migration and deploy and after going back (`rehearse.mjs`) |

### Rehearsing on Cloudflare

`tools/rehearsal/rehearse.mjs --cloudflare` runs the rehearsal of `docs/operations.md` §5 on real
Cloudflare: real D1 databases read, filled and deleted, Time Travel, the build's own permissions, a
restore after the live database is gone, and the way back past the deploy that adds the Durable
Object classes, which no local run can show. It uses a Worker called `zumros-tv-prova`, databases
whose names begin with that, and made-up data. The owner agreed to it on 2026-12-30. **It has not
been run on Cloudflare yet.** On 2026-12-30 the whole of it ran with the real wrangler, in its
remote mode, against a stand-in for Cloudflare that is not in the repository.

- **What it touches.** The rehearsal's stand-in for wrangler refuses every command about another
  name, the live Worker's included, and everything when the build belongs to another project
  (`tools/rehearsal/guard.test.mjs`). Of the rest of the account it reads the names of the databases,
  to find its own and to count the room. Cloudflare's build token is valid for the whole account, so
  this guard is what keeps the two apart. `server/scripts/own-project.mjs` is one from the other side:
  it stops in the build of any project but the one `server/wrangler.toml` names. The deploy script
  loads it first, and wrangler runs it before it deploys (`[build]` in that file). Without it a plain
  `wrangler deploy` in `server/` would put the rehearsal's Worker on the live database, which wrangler
  finds by its name.
- **What the dashboard is given.** A folder of the rehearsal's own, `tools/rehearsal/cloudflare`, as
  the root directory. Its `wrangler.toml` holds the name `zumros-tv-prova` and nothing else, so the
  commands Cloudflare fills in by itself end there without a deploy, and its bot has no other name to
  propose for `server/wrangler.toml`. `start.sh` begins the rehearsal.
- **What it finds out first.** Whether it is apart from the live project (`tools/rehearsal/apart.mjs`):
  where a deploy from this build goes; that no version it deploys names another Worker, database, id,
  route or domain; and that the guard really refuses 33 commands about the live project here, tried
  with a stand-in in place of wrangler, so that even a broken guard reaches nothing. Then it asks the
  account whether anything of an earlier rehearsal is there and whether there is room. One no, and it
  ends without having touched anything. At the end it counts the account's other databases again.
- **What it deletes.** On the way, only what it made itself and no longer needs: a half-filled copy,
  superseded copies, and the database that plays the one that is gone. At the end nothing: the Worker
  and five databases stay, and the log names them.
- **What a build does** is one word in `tools/rehearsal/on-cloudflare`: `nothing`, the rule;
  `rehearse`; or `delete`, once the owner has agreed, which removes the rehearsal's databases and
  empties its Worker. The command in the dashboard stays the same. A rehearsal does not begin while
  something of an earlier one is there.
- **What it says.** The build log ends with a line for each part (apart from the live project, setting
  up, backup, migration, new version, rollback, restore, Time Travel), everything that failed or was
  skipped, how each restored database stood beside its copy, what is still there and what was made
  and deleted on the way. The whole log, without addresses, ids and keys, is also the page at the
  rehearsal Worker's own address, except when the rehearsal did not begin.
- **How long.** Cloudflare ends a build after 20 minutes; the rehearsal stops itself after 16.

Without a computer, in the Cloudflare dashboard. The Worker is made first, from Cloudflare's own
sample, and connected to the repository second. The form that imports a repository ends in **Save and
Deploy**: it builds at once, and a new Worker takes the default branch, the live version's, until that
is changed in its settings.

1. **Workers & Pages → Create application → Create Worker** (or **Hello World**), not GitHub. Name:
   **`zumros-tv-prova`**, exactly; press **Deploy** only once the box shows that name. This puts
   Cloudflare's sample there, without anything from this repository. The live project stays as it is.
2. In that Worker, **Settings → Builds → Connect**, the same repository:

   | Field | Value |
   |---|---|
   | Git branch | the branch to rehearse, never the default branch |
   | Build command | leave empty |
   | Deploy command | `bash start.sh` |
   | Root directory | `tools/rehearsal/cloudflare` |
   | Preview builds | off |

   Connecting builds nothing; the next push to that branch does, and `nothing` in `on-cloudflare`
   makes it touch nothing. Look at the saved settings before the first push.
3. Push `rehearse` to that branch. Every push to it starts a build, so push nothing more until the
   rehearsal has ended, and then `nothing`.
4. Read the log and decide about what was left: push `delete`, then delete the project in the
   dashboard.

**If a field is wrong.** On 2026-12-30 the likely mistakes were tried with the real wrangler against
the stand-in: root directory, deploy command and branch. On this branch none of 13 combinations
reached the live Worker or database. On the default branch, which has no lock until this version is
merged, two of 6 did: root directory `server` with the dashboard's own `npx wrangler deploy`, and the
live project's own deploy command. That is why that branch is not built.
