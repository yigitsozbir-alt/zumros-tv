import { ADMIN, auditEntry, DASHBOARD, DEVICES, event, KDF, M3U_SOURCE, SESSION, VIEWER, XTREAM_SOURCE } from './data';
import type { Role } from '../lib/types';
import { error, FakeApi, installFakeApi } from './fakeApi';

export * from './data';

/** A fake API with every panel read answered, signed in as the admin unless told otherwise. */
export function fakeServer({ signedIn = true, role = 'admin' }: { signedIn?: boolean; role?: Role } = {}): FakeApi {
  const session = role === 'admin' ? SESSION : { ...SESSION, user: { ...VIEWER } };
  const api = installFakeApi();
  api
    .on('GET', '/me', signedIn ? { body: session } : error(401, 'unauthorized'))
    .on('GET', '/setup', { body: { setupRequired: false } })
    // The real time of the request, so the clock-skew check sees no skew however slow the run.
    .on('GET', '/health', () => ({ body: { ok: true, apiVersion: 1, serverTime: Date.now() } }))
    .on('POST', '/auth/prelogin', { body: { kdf: KDF } })
    .on('POST', '/auth/logout', { status: 204 })
    .on('GET', '/admin/dashboard', { body: DASHBOARD })
    .on('GET', '/me/sources', { body: { sources: [M3U_SOURCE, XTREAM_SOURCE], shared: [] } })
    .on('GET', '/admin/sources', { body: { sources: [], owned: [] } })
    .on('GET', '/me/devices', { body: { devices: [SESSION.device] } })
    .on('GET', '/friends', { body: { friends: [], incoming: [], outgoing: [], codeExpiresAt: null } })
    .on('GET', '/rooms', { body: { room: null, invites: [] } })
    .on('POST', '/rooms/:id/live-ticket', { status: 201, body: { ticket: 'ticket.test', expiresAt: 0 } })
    .on('GET', '/me/sources/:id', (_req, { id }) => {
      const source = [M3U_SOURCE, XTREAM_SOURCE].find((s) => s.id === id);
      return source ? { body: { source } } : error(404, 'not_found');
    })
    .on('GET', '/admin/users', { body: { users: [ADMIN, VIEWER] } })
    .on('GET', '/admin/devices', { body: { devices: DEVICES } })
    .on('GET', '/admin/diagnostics', { body: { events: [event('e1')], nextBefore: null } })
    .on('GET', '/admin/audit', { body: { entries: [auditEntry('a1')], nextBefore: null } });
  return api;
}
