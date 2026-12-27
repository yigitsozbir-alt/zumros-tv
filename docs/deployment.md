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
4. Press **Deploy**. `npm run deploy` (`server/scripts/deploy.mjs`) then:
   - applies the new database migrations, once there is a database: they only add to it, so
     the running version keeps working meanwhile;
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
kept, and only new migrations are applied, before the new code goes live.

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
cd ../server && npm ci && npm run db:migrate:remote && npx wrangler deploy
```

With Cloudflare's Git build, merging into the production branch does all of this by itself.
Migrations are applied in order and only once. Deploy reviewed code from the default branch
only. CI's **Backend, web and integration** workflow builds the same bundle without
deploying (`zumros-tv-worker-bundle` artifact) as a check.

### Going back

Note the time before a deploy with new migrations. D1's Time Travel can return the database
to any minute of the last 7 days on the Free plan, from a computer
(`wrangler d1 time-travel restore`); what was written since is lost.

The Worker has two Durable Object classes since Watch Party. Cloudflare does not roll back
past a deploy that adds one, and is expected to refuse a version without it. To run an earlier
version again, deploy its code with the present `wrangler.toml` and migrations, and with these
classes exported from `src/index.ts`:

```ts
import { DurableObject } from "cloudflare:workers";
export class RoomObject extends DurableObject {}
export class InboxObject extends DurableObject {}
```

Rehearsed with made-up data in a local Worker only: the version before rooms passes its own
tests this way, and each account keeps its own sources. That version's administrator page
lists every source by name and host again, other people's included.
