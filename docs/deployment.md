# Deploying ZUMROS TV

How the owner puts the backend and the admin panel online, creates the two accounts, adds
sources and points the app at the server. Everything here is done by the owner, with the
owner's own Cloudflare account; this repository contains no deployment address, account or
secret, and nothing has been deployed from it.

Why Cloudflare and not Firebase: `docs/backend.md` §1. **There is nothing to configure in
Firebase**: the project does not use it.

Time needed: about 30 minutes. Cost: the Cloudflare Workers Free plan; no billing account is
needed. Check the plan's current limits on the day (`docs/backend.md` §1).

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
npx wrangler d1 create zumros-tv      # prints the new database's id
```

Copy the printed `database_id` into `server/wrangler.toml`, replacing
`00000000-0000-0000-0000-000000000000`. The id is not a secret; commit the change on a
branch so later deployments use it. Then create the tables:

```bash
npm run db:migrate:remote
```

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
2. **Users → Create user**: username `zumra`, display name, role **User**.
3. The panel shows an invite link once (valid 7 days). Give it to Zümra privately, in
   person or through a private message, never in a public place.
4. Zümra opens the link, chooses her own password, and can then sign in on her phone and TV.
   Nobody else ever sees her password.

The server allows at most two accounts (`MAX_USERS` in `wrangler.toml`). Public
registration does not exist.

## 6. Add the sources

Panel → **Sources → Add source**. Add only sources you are authorized to use.
- **M3U / M3U8:** a name and the playlist address.
- **Xtream Codes:** a name, the server address, the username and the password (live TV only).

A new source is shared with both accounts. The Access section on the source's page narrows
that. **Test** asks the server to reach the source once (`docs/backend.md` §6); some
providers block data-centre addresses, so a failed test does not always mean the source
fails at home. Devices pick up changes the next time they start, resume or press Check
again.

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
- [ ] Yiğit can sign in to the panel; Zümra cannot (the panel answers that it is for the
  administrator).
- [ ] The source appears on Zümra's phone and TV after sign-in; the only source opens
  by itself.
- [ ] Disabling the source in the panel stops it on both devices at their next check.
- [ ] Revoking a device in **Devices** signs it out at its next request.

## 9. Updating

```bash
git pull
cd admin && npm ci && npm run build
cd ../server && npm ci && npm run db:migrate:remote && npx wrangler deploy
```

Migrations are applied in order and only once. Deploy reviewed code from the default branch
only. CI's **Backend, web and integration** workflow builds the same bundle without
deploying (`zumros-tv-worker-bundle` artifact) as a check.
