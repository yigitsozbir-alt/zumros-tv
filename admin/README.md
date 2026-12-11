# ZUMROS TV admin panel

The administrator's web panel: sources, users, devices, diagnostics, audit history and
settings. React + TypeScript, built with Vite. It uses only the routes in `docs/api.md`.

## Commands

Node 22 and npm.

```bash
npm ci                 # install exactly what package-lock.json lists
npm run dev            # dev server; /api is proxied to the Worker at http://127.0.0.1:8787
npm run build          # production build into dist/
npm run preview        # serve dist/ with the production Content-Security-Policy
npm test               # Vitest: unit and component tests against a fake API (jsdom)
npm run typecheck      # app, tests and Node-side config
npm run e2e            # build, then Playwright at 375×812 and 1440×900
```

`npm run e2e` uses the Chromium already installed on the machine (`PLAYWRIGHT_BROWSERS_PATH`)
and fakes the API with `page.route`. Screenshots of every page go to `e2e/screenshots/`,
which git ignores.

## How it is served

The backend Worker (`server/`) serves `dist/` as static assets on the same origin as the
API: the panel under `/`, the API under `/api/v1`. Unknown paths must fall back to
`index.html`, because the panel routes in the browser (`/sources/…`, `/invite?code=…`).

The build has no inline script or style, so the Worker can send a strict policy:

```
Content-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self';
  connect-src 'self'; img-src 'self' data:; base-uri 'none'; frame-ancestors 'none'
```

`vite preview` sends the same header (`vite.config.ts`), so the e2e run checks it.

The panel keeps nothing in `localStorage` or `sessionStorage`. The session is the API's
HttpOnly cookie, and every request other than a GET sends `X-Zumros-Csrf: 1`. Passwords
become a PBKDF2 key in the browser (`src/lib/crypto.ts`) and are never sent.

## Where things live

- **Text:** every user-visible string is in `src/strings.ts`, in Turkish like the app (owner,
  2026-12-11); `index.html` declares the page Turkish, which the upper-case labels need (i → İ).
  Dates and numbers follow the browser. The API's own error sentences are English and are
  shown only for a code the panel has no text for; a test fails when the server's list of
  codes holds one.
- **Design tokens:** colours, type, spacing, radii and breakpoints are in
  `src/styles/tokens.css`. Contrast ratios are noted there. Components have their own CSS
  next to them and use only the tokens.
- **API client and error mapping:** `src/lib/api.ts`, `src/lib/errors.ts`.
- **Router:** `src/lib/router.tsx`, a small history-API router.
- **Pages:** `src/pages/`. **Shared components:** `src/components/`.
- **Tests:** `src/**/*.test.ts(x)`. The fake API and synthetic fixtures (example.com and
  `.invalid` hosts only) are in `src/test/`. The responsive checks are in `e2e/`.
