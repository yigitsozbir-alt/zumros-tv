import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { error, installFakeApi } from '../test/fakeApi';
import { api, ApiError, apiRequest, parseRetryAfter, setUnauthorizedHandler, sourcesOf } from './api';
import { describeError, fieldErrors } from './errors';

afterEach(() => setUnauthorizedHandler(null));

describe('apiRequest', () => {
  it('sends GET requests without the CSRF header, with the cookie', async () => {
    const fake = installFakeApi().on('GET', '/admin/users', { body: { users: [] } });
    await api.users();
    const request = fake.last('GET', '/admin/users');
    expect(request.headers.get('X-Zumros-Csrf')).toBeNull();
    expect(request.headers.get('Accept')).toBe('application/json');
    expect(request.credentials).toBe('same-origin');
  });

  it('sends every other method with X-Zumros-Csrf: 1 and a JSON body', async () => {
    const fake = installFakeApi()
      .on('POST', '/me/sources/s1/refresh', { body: { source: {} } })
      .on('PATCH', '/me/sources/s1', { body: { source: {} } })
      .on('DELETE', '/me/sources/s1', { status: 204 });

    await sourcesOf(null).refresh('s1');
    await sourcesOf(null).update('s1', { name: 'New' });
    await expect(sourcesOf(null).remove('s1')).resolves.toBeUndefined();

    for (const request of fake.requests) expect(request.headers.get('X-Zumros-Csrf')).toBe('1');
    expect(fake.last('PATCH', '/me/sources/s1').headers.get('Content-Type')).toBe('application/json');
    expect(fake.last('PATCH', '/me/sources/s1').body).toEqual({ name: 'New' });
  });

  it('builds queries without empty values', async () => {
    const fake = installFakeApi().on('GET', '/admin/diagnostics', { body: { events: [], nextBefore: null } });
    await api.diagnostics({ kind: 'playback_error', sourceId: undefined, before: null });
    const query = fake.last('GET', '/admin/diagnostics').query;
    expect(Object.fromEntries(query)).toEqual({ kind: 'playback_error', limit: '50' });
  });

  it('turns the error body into an ApiError with its fields', async () => {
    installFakeApi().on(
      'POST',
      '/me/sources',
      error(400, 'validation_failed', { fields: { 'xtream.server': 'invalid', name: 'too_long' } }),
    );
    const failure = await sourcesOf(null).create({ name: 'x', kind: 'xtream' }).catch((e: unknown) => e);
    expect(failure).toBeInstanceOf(ApiError);
    expect(failure).toMatchObject({ status: 400, code: 'validation_failed' });
    expect(fieldErrors(failure, { 'xtream.server': 'server' })).toEqual({ server: 'Geçerli değil.', name: 'Çok uzun.' });
  });

  it('maps wildcard paths onto one field', async () => {
    const failure = new ApiError(400, 'validation_failed', 'x', { 'password.salt': 'invalid' });
    expect(fieldErrors(failure, { 'password.*': 'password' })).toEqual({ password: 'Geçerli değil.' });
  });

  it('reads Retry-After on 429 and says when to try again', async () => {
    installFakeApi().on('POST', '/auth/prelogin', error(429, 'rate_limited', {}, { 'Retry-After': '42' }));
    const failure = await api.prelogin('ada').catch((e: unknown) => e);
    expect(failure).toMatchObject({ code: 'rate_limited', retryAfter: 42 });
    expect(describeError(failure)).toBe('Çok fazla deneme. 42 saniye sonra tekrar dene.');
  });

  it('reads Retry-After given as a date', () => {
    const now = Date.parse('2026-12-09T10:00:00Z');
    expect(parseRetryAfter('Wed, 09 Dec 2026 10:02:00 GMT', now)).toBe(120);
    expect(parseRetryAfter(null)).toBeNull();
    expect(parseRetryAfter('soon')).toBeNull();
  });

  it('reports a session that ended, but not wrong credentials', async () => {
    const handler = vi.fn();
    setUnauthorizedHandler(handler);
    installFakeApi()
      .on('GET', '/admin/users', error(401, 'unauthorized'))
      .on('POST', '/me/password', error(401, 'invalid_credentials'))
      .on('GET', '/me', error(401, 'unauthorized'));

    await expect(api.users()).rejects.toMatchObject({ code: 'unauthorized' });
    expect(handler).toHaveBeenCalledTimes(1);

    await expect(
      api.changePassword({ currentAuthKey: 'k', password: { salt: 's', iterations: 600000, authKey: 'a' } }),
    ).rejects.toMatchObject({ code: 'invalid_credentials' });
    // GET /me at start-up only asks whether a session exists.
    await expect(api.me()).rejects.toMatchObject({ code: 'unauthorized' });
    expect(handler).toHaveBeenCalledTimes(1);
  });

  it('keeps an account and a source inside their own places of the address', async () => {
    const path = '/admin/users/a%2F..%2Fb/sources/c%3Fd';
    const fake = installFakeApi().on('GET', path, { body: { source: {} } });
    await sourcesOf('a/../b').get('c?d');
    expect(fake.to('GET', path)).toHaveLength(1);
  });

  it('turns a failed connection into a network error', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));
    const failure = await apiRequest('GET', '/health').catch((e: unknown) => e);
    expect(failure).toMatchObject({ code: 'network', status: 0 });
    expect(describeError(failure)).toMatch(/Sunucuya ulaşılamadı/);
  });

  it('keeps the status meaning when the error body is not JSON', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('<html>Bad gateway</html>', { status: 502 })));
    const failure = await apiRequest('GET', '/health').catch((e: unknown) => e);
    expect(failure).toMatchObject({ code: 'internal', status: 502 });
    expect(describeError(failure)).toMatch(/Sunucuda bir şeyler ters gitti/);
  });

  it('describes known codes with the overrides a page gives', () => {
    const failure = new ApiError(403, 'forbidden', 'Server text');
    expect(describeError(failure, { forbidden: 'Use the app.' })).toBe('Use the app.');
    expect(describeError(new ApiError(409, 'something_new', 'Server sentence.'))).toBe('Server sentence.');
  });

  it('has a sentence of its own for every code the server answers the panel with', () => {
    const server = readFileSync(resolve(import.meta.dirname, '../../../server/src/http.ts'), 'utf8');
    const table = /const MESSAGES[^{]*\{([^}]*)\}/.exec(server)?.[1] ?? '';
    const codes = [...table.matchAll(/^\s*([a-z_]+):/gm)].map((match) => match[1]);
    expect(codes).toContain('account_disabled');
    // The synced documents answer with these, and only the app asks for those; the last one
    // answers a request for a room's WebSocket that is none, which no page makes.
    const appOnly = ['precondition_failed', 'precondition_required', 'upgrade_required'];
    for (const code of [...codes, 'pairing_not_found'].filter((c) => !appOnly.includes(c))) {
      const status = code === 'internal' ? 500 : 400;
      expect(describeError(new ApiError(status, code, 'Server sentence.')), code).not.toBe('Server sentence.');
    }
  });
});
