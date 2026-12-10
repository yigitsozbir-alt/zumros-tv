import { mkdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { expect, test, type Locator, type Page, type TestInfo } from '@playwright/test';
import {
  ADMIN,
  auditEntry,
  DASHBOARD,
  DEVICES,
  event,
  KDF,
  M3U_SOURCE,
  SESSION,
  VIEWER,
  XTREAM_SOURCE,
} from '../src/test/data';

const SCREENSHOTS = fileURLToPath(new URL('./screenshots/', import.meta.url));
mkdirSync(SCREENSHOTS, { recursive: true });

const NAV_LINKS = ['Dashboard', 'Sources', 'Users', 'Devices', 'Diagnostics', 'Audit history', 'Settings'];

/** A long unbroken value, to catch text that would push the page sideways. */
const LONG_KEY = 'a-very-long-channel-key-without-any-spaces-at-all.example.invalid';

interface FakeOptions {
  signedIn?: boolean;
  setupRequired?: boolean;
}

interface Reply {
  status: number;
  body?: unknown;
}

function reply(method: string, path: string, { signedIn = true, setupRequired = false }: FakeOptions): Reply | null {
  const ok = (body: unknown): Reply => ({ status: 200, body });
  if (method === 'GET' && path === '/health') return ok({ ok: true, apiVersion: 1, serverTime: Date.now() });
  if (method === 'GET' && path === '/setup') return ok({ setupRequired });
  if (method === 'GET' && path === '/me') {
    return signedIn ? ok(SESSION) : { status: 401, body: { error: { code: 'unauthorized', message: 'Sign in.' } } };
  }
  if (method === 'POST' && path === '/auth/prelogin') return ok({ kdf: KDF });
  if (!signedIn || method !== 'GET') return null;
  switch (path) {
    case '/admin/dashboard':
      return ok({
        ...DASHBOARD,
        recentErrors: [event('e1'), event('e2', { kind: 'playlist_error', code: 'http_404', channelKey: LONG_KEY })],
        recentAudit: [auditEntry('a1'), auditEntry('a2', { action: 'device.revoke', targetType: 'device' })],
      });
    case '/admin/sources':
      return ok({ sources: [M3U_SOURCE, XTREAM_SOURCE] });
    case `/admin/sources/${M3U_SOURCE.id}`:
      return ok({ source: M3U_SOURCE });
    case '/admin/users':
      return ok({ users: [ADMIN, VIEWER, { ...VIEWER, id: 'u-off', username: 'old.account', displayName: 'Old account', disabled: true, activeDevices: 0 }] });
    case '/admin/devices':
      return ok({ devices: DEVICES });
    case '/admin/diagnostics':
      return ok({
        events: [
          event('e1'),
          event('e2', { kind: 'playlist_error', code: 'http_404', channelKey: LONG_KEY, detail: `GET ${LONG_KEY}/playlist.m3u8` }),
          event('e3', { kind: 'playlist_loaded', code: null, channelKey: null, detail: null, stats: { channels: 1200, categories: 30, skipped: 2, truncated: false } }),
        ],
        nextBefore: 'cursor-1',
      });
    case '/admin/audit':
      return ok({
        entries: [
          auditEntry('a1'),
          auditEntry('a2', { action: 'auth.login_failed', actor: null, targetType: null, targetId: null, detail: { username: LONG_KEY } }),
          auditEntry('a3', { action: 'user.update', targetType: 'user', targetId: VIEWER.id, detail: { disabled: true } }),
        ],
        nextBefore: 'cursor-1',
      });
    default:
      return null;
  }
}

interface Watch {
  unhandled: string[];
  problems: string[];
}

async function fakeApi(page: Page, options: FakeOptions = {}): Promise<Watch> {
  const watch: Watch = { unhandled: [], problems: [] };
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request();
    const path = new URL(request.url()).pathname.replace(/^\/api\/v1/, '');
    const answer = reply(request.method(), path, options);
    if (!answer) {
      watch.unhandled.push(`${request.method()} ${path}`);
      await route.fulfill({ status: 404, json: { error: { code: 'not_found', message: 'Not found.' } } });
      return;
    }
    await route.fulfill({ status: answer.status, json: answer.body });
  });
  page.on('pageerror', (err) => watch.problems.push(`page error: ${err.message}`));
  page.on('console', (msg) => {
    // A 401 from GET /me before signing in is expected; anything else logged as an error is not.
    if (msg.type() === 'error' && !msg.text().startsWith('Failed to load resource')) {
      watch.problems.push(`console: ${msg.text()}`);
    }
  });
  await page.addInitScript(() => {
    document.addEventListener('securitypolicyviolation', (e) => {
      console.error(`CSP violation: ${e.violatedDirective} ${e.blockedURI}`);
    });
  });
  return watch;
}

async function expectNoHorizontalScroll(page: Page) {
  const overflow = await page.evaluate(() => {
    const doc = document.documentElement;
    const wide = [...document.querySelectorAll<HTMLElement>('body *')]
      .filter((el) => {
        const r = el.getBoundingClientRect();
        if (r.width === 0 || r.right <= window.innerWidth + 1) return false;
        // Content inside a horizontally scrolling or clipping container is not page overflow.
        for (let p = el.parentElement; p && p !== document.body; p = p.parentElement) {
          const style = getComputedStyle(p);
          if (style.overflowX !== 'visible') return false;
        }
        return getComputedStyle(el).position !== 'fixed' || r.left < window.innerWidth;
      })
      .slice(0, 3)
      .map((el) => `${el.tagName.toLowerCase()}.${el.className} right=${Math.round(el.getBoundingClientRect().right)}`);
    return { scroll: doc.scrollWidth - doc.clientWidth, wide };
  });
  expect(overflow.scroll, `page scrolls sideways; widest: ${overflow.wide.join(', ')}`).toBeLessThanOrEqual(0);
  expect(overflow.wide, 'elements reach past the right edge').toEqual([]);
}

/** Visible, inside the viewport once scrolled to, and not covered by anything else. */
async function expectUnobstructed(locator: Locator) {
  await expect(locator).toBeVisible();
  const verdict = await locator.evaluate((el) => {
    el.scrollIntoView({ block: 'center', inline: 'nearest' });
    const r = el.getBoundingClientRect();
    if (r.width < 24 || r.height < 24) return `too small: ${Math.round(r.width)}×${Math.round(r.height)}`;
    if (r.left < 0 || r.right > window.innerWidth || r.top < 0 || r.bottom > window.innerHeight) {
      return `outside the viewport: ${Math.round(r.left)},${Math.round(r.top)}–${Math.round(r.right)},${Math.round(r.bottom)}`;
    }
    const cy = r.top + r.height / 2;
    const cx = r.left + r.width / 2;
    const points: [number, number][] = [
      [cx, cy],
      [r.left + 4, cy],
      [r.right - 4, cy],
      [cx, r.top + 3],
      [cx, r.bottom - 3],
    ];
    for (const [x, y] of points) {
      const hit = document.elementFromPoint(x, y);
      if (!hit || !(hit === el || el.contains(hit))) {
        return `covered at ${Math.round(x)},${Math.round(y)} by ${hit ? hit.outerHTML.slice(0, 120) : 'nothing'}`;
      }
    }
    return 'ok';
  });
  expect(verdict, await locator.evaluate((el) => el.outerHTML.slice(0, 120))).toBe('ok');
}

async function expectNavReachable(page: Page, info: TestInfo, shot: string | null) {
  if (info.project.name === 'mobile') {
    await expect(page.getByRole('navigation', { name: 'Main' })).toBeHidden();
    const menu = page.getByRole('button', { name: 'Open menu' });
    await expectUnobstructed(menu);
    await menu.click();
    const drawer = page.getByRole('dialog', { name: 'Menu' });
    await expect(drawer).toBeVisible();
    for (const name of NAV_LINKS) await expectUnobstructed(drawer.getByRole('link', { name }));
    await expectUnobstructed(drawer.getByRole('button', { name: 'Sign out' }));
    await expectNoHorizontalScroll(page);
    if (shot) await page.screenshot({ path: `${SCREENSHOTS}${info.project.name}-${shot}-menu.png` });
    await page.keyboard.press('Escape');
    await expect(drawer).toBeHidden();
    await expect(menu).toBeFocused();
  } else {
    await expect(page.getByRole('button', { name: 'Open menu' })).toBeHidden();
    const nav = page.getByRole('navigation', { name: 'Main' });
    for (const name of NAV_LINKS) await expectUnobstructed(nav.getByRole('link', { name }));
    await expectUnobstructed(page.getByRole('complementary').getByRole('button', { name: 'Sign out' }));
  }
}

async function screenshot(page: Page, info: TestInfo, name: string) {
  await page.evaluate(() => window.scrollTo(0, 0));
  await page.screenshot({ path: `${SCREENSHOTS}${info.project.name}-${name}.png`, fullPage: true });
}

test.use({ reducedMotion: 'reduce' });

interface PageCase {
  name: string;
  path: string;
  heading: string;
  primary: (page: Page) => Locator[];
}

const main = (page: Page) => page.getByRole('main');

const SIGNED_IN: PageCase[] = [
  {
    name: 'dashboard',
    path: '/',
    heading: 'Dashboard',
    primary: (p) => [main(p).getByRole('button', { name: 'Create sign-in code' }), main(p).getByRole('link', { name: 'Add source' })],
  },
  {
    name: 'sources',
    path: '/sources',
    heading: 'Sources',
    primary: (p) => [
      main(p).getByRole('link', { name: 'Add source' }),
      main(p).getByRole('button', { name: 'Test connectivity: Home playlist' }),
      main(p).getByRole('link', { name: 'Edit: Provider' }),
    ],
  },
  {
    name: 'source-new',
    path: '/sources/new',
    heading: 'Add source',
    primary: (p) => [main(p).getByRole('button', { name: 'Add source' })],
  },
  {
    name: 'source-edit',
    path: `/sources/${M3U_SOURCE.id}`,
    heading: M3U_SOURCE.name,
    primary: (p) => [main(p).getByRole('button', { name: 'Save changes' }), main(p).getByRole('button', { name: /^Test connectivity/ })],
  },
  {
    name: 'users',
    path: '/users',
    heading: 'Users',
    primary: (p) => [main(p).getByRole('button', { name: 'Create user' }), main(p).getByRole('button', { name: 'Sign-in code: Zed' })],
  },
  {
    name: 'devices',
    path: '/devices',
    heading: 'Devices',
    primary: (p) => [main(p).getByRole('button', { name: 'Revoke: Living room TV' })],
  },
  {
    name: 'diagnostics',
    path: '/diagnostics',
    heading: 'Diagnostics',
    primary: (p) => [main(p).getByRole('button', { name: 'Load more' })],
  },
  {
    name: 'audit',
    path: '/audit',
    heading: 'Audit history',
    primary: (p) => [main(p).getByRole('button', { name: 'Load more' })],
  },
  {
    name: 'settings',
    path: '/settings',
    heading: 'Settings',
    primary: (p) => [
      main(p).getByRole('button', { name: 'Change password' }),
      main(p).getByRole('button', { name: 'Create sign-in code' }),
      main(p).getByRole('button', { name: 'Sign out' }),
    ],
  },
];

const PUBLIC: (PageCase & { options: FakeOptions })[] = [
  {
    name: 'sign-in',
    path: '/sign-in',
    heading: 'Sign in to the admin panel',
    options: { signedIn: false },
    primary: (p) => [p.getByRole('button', { name: 'Sign in' })],
  },
  {
    name: 'setup',
    path: '/setup',
    heading: 'Set up ZUMROS TV',
    options: { signedIn: false, setupRequired: true },
    primary: (p) => [p.getByRole('button', { name: 'Create administrator' })],
  },
  {
    name: 'invite',
    path: '/invite?code=7KQ4MZ2P',
    heading: 'Set your password',
    options: { signedIn: false },
    primary: (p) => [p.getByRole('button', { name: 'Set password' })],
  },
];

for (const c of SIGNED_IN) {
  test(`${c.name} fits the screen`, async ({ page }, info) => {
    const watch = await fakeApi(page);
    await page.goto(c.path);
    await expect(page.getByRole('heading', { level: 1, name: c.heading })).toBeVisible();
    for (const locator of c.primary(page)) await expect(locator).toBeVisible();
    await expect(page.getByRole('status').filter({ hasText: 'Loading' })).toHaveCount(0);

    await expectNoHorizontalScroll(page);
    await screenshot(page, info, c.name);
    for (const locator of c.primary(page)) await expectUnobstructed(locator);
    await expectNavReachable(page, info, c.name === 'dashboard' ? c.name : null);

    expect(watch.unhandled, 'requests the fake API does not answer').toEqual([]);
    expect(watch.problems).toEqual([]);
  });
}

for (const c of PUBLIC) {
  test(`${c.name} fits the screen`, async ({ page }, info) => {
    const watch = await fakeApi(page, c.options);
    await page.goto(c.path);
    await expect(page.getByRole('heading', { level: 1, name: c.heading })).toBeVisible();
    if (c.name === 'invite') await expect(page).toHaveURL(/\/invite$/);

    await expectNoHorizontalScroll(page);
    await screenshot(page, info, c.name);
    for (const locator of c.primary(page)) await expectUnobstructed(locator);

    expect(watch.unhandled).toEqual([]);
    expect(watch.problems).toEqual([]);
  });
}

test('dialogs fit the screen and keep their buttons reachable', async ({ page }, info) => {
  const watch = await fakeApi(page);

  await page.goto('/users');
  await main(page).getByRole('button', { name: 'Create user' }).click();
  const create = page.getByRole('dialog', { name: 'Create user' });
  await expect(create).toBeVisible();
  await expectNoHorizontalScroll(page);
  await expectUnobstructed(create.getByRole('button', { name: 'Create user' }));
  await expectUnobstructed(create.getByRole('button', { name: 'Cancel' }));
  await page.screenshot({ path: `${SCREENSHOTS}${info.project.name}-dialog-create-user.png` });
  await page.keyboard.press('Escape');
  await expect(create).toBeHidden();

  await page.goto('/sources');
  await main(page).getByRole('button', { name: 'Delete: Home playlist' }).click();
  const confirm = page.getByRole('alertdialog', { name: /Delete Home playlist/ });
  await expect(confirm).toBeVisible();
  await expectNoHorizontalScroll(page);
  await expectUnobstructed(confirm.getByRole('button', { name: 'Cancel' }));
  await expectUnobstructed(confirm.getByRole('button', { name: /^Delete/ }));
  await page.screenshot({ path: `${SCREENSHOTS}${info.project.name}-dialog-delete-source.png` });

  expect(watch.unhandled).toEqual([]);
  expect(watch.problems).toEqual([]);
});

test('the built page has no inline script or style', async ({ request }) => {
  const html = await (await request.get('/')).text();
  expect(html).not.toMatch(/<script(?![^>]*\bsrc=)[^>]*>/);
  expect(html).not.toMatch(/\sstyle="/);
  const csp = (await request.get('/')).headers()['content-security-policy'];
  expect(csp).toContain("script-src 'self'");
});
