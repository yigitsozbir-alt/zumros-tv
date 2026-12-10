# ZUMROS TV server

The `/api/v1` API (`docs/api.md`) and the admin panel's host, as one Cloudflare
Worker with a D1 database. Design and limits: `docs/backend.md`.

Requires Node.js 22 or later. No runtime dependencies; everything below is a
dev dependency.

## Commands

```bash
npm ci                     # install the locked dev dependencies
npm test                   # Vitest in workerd, with a local D1 per test file
npm run typecheck          # tsc --noEmit over src/ and test/
npm run build              # wrangler deploy --dry-run into dist/; needs ../admin/dist
npm run dev                # local Worker on http://localhost:8787
npm run db:migrate:local   # apply migrations/ to the local D1 used by `npm run dev`
npm run db:migrate:remote  # apply migrations/ to the production D1
```

## Local development

1. Copy `.dev.vars.example` to `.dev.vars` (git ignores it) and fill in your own
   values: `PEPPER` and `SOURCE_KEY` are base64 of 32 random bytes each,
   `BOOTSTRAP_TOKEN` is at least 32 characters. The file shows how to generate them.
2. `npm run db:migrate:local`
3. Build the admin panel into `../admin/dist`, then `npm run dev`.
4. Create the first admin with `POST /api/v1/setup` and the bootstrap token.

`MAX_USERS` (default `"2"`) is a plain variable in `wrangler.toml`.

In production, `npm run deploy` (`scripts/deploy.mjs`, tested by `npm run test:deploy`)
deploys, creates `PEPPER` and `SOURCE_KEY` if they are missing and applies the migrations.
`wrangler.toml` has no `database_id`: the first deploy creates the database and wrangler
finds it by name. Add `BOOTSTRAP_TOKEN` yourself and remove it once setup is done
(`docs/deployment.md`).

## Tests

`npm test` runs every file in `test/` inside workerd through
`@cloudflare/vitest-plugin`. Each test file gets its own isolated D1 database;
`test/setup.ts` applies `migrations/` to it first. The tests use only obviously
fake secrets (set in `vitest.config.ts`) and `example.com` addresses. Outbound
`fetch` is stubbed, so no test contacts the network. Static assets come from
`test/assets/`, so the tests do not need the admin build.
