import { screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { error } from './fakeApi';
import { ADMIN, fakeServer, KDF, SESSION } from './fixtures';
import { findHeading, nodeAuthKey, renderApp } from './render';

const SIGN_IN = 'Yönetim paneline giriş yap';

describe('sign in', () => {
  it('derives the key with the prelogin parameters and signs in as a web device', async () => {
    const api = fakeServer({ signedIn: false }).on('POST', '/auth/login', { body: { session: SESSION } });
    const { user } = renderApp('/');

    await findHeading(SIGN_IN);
    expect(window.location.pathname).toBe('/sign-in');
    await user.type(screen.getByLabelText('Kullanıcı adı'), 'Ada');
    await user.type(screen.getByLabelText('Parola'), 'a strong password');
    await user.click(screen.getByRole('button', { name: 'Giriş yap' }));

    await findHeading('Genel bakış');
    expect(window.location.pathname).toBe('/');
    expect(api.last('POST', '/auth/prelogin').body).toEqual({ username: 'ada' });
    expect(api.last('POST', '/auth/login').body).toEqual({
      username: 'ada',
      authKey: nodeAuthKey('a strong password', KDF.salt, KDF.iterations),
      client: 'web',
      device: { name: expect.any(String), platform: 'web', appVersion: '0.1.0' },
    });
    const device = (api.last('POST', '/auth/login').body as { device: { name: string } }).device;
    expect(device.name.length).toBeGreaterThan(0);
    expect(device.name.length).toBeLessThanOrEqual(60);
  });

  it.each([
    ['invalid_credentials', error(401, 'invalid_credentials'), 'Kullanıcı adı ya da parola yanlış.'],
    ['admin_only', error(403, 'admin_only'), 'Bu panel yönetici içindir. ZUMROS TV uygulamasını kullan.'],
    ['account_disabled', error(403, 'account_disabled'), 'Bu hesap devre dışı.'],
    [
      'rate_limited',
      error(429, 'rate_limited', {}, { 'Retry-After': '30' }),
      'Çok fazla deneme. 30 saniye sonra tekrar dene.',
    ],
  ])('explains %s', async (_code, reply, message) => {
    fakeServer({ signedIn: false }).on('POST', '/auth/login', reply);
    const { user } = renderApp('/sign-in');

    await findHeading(SIGN_IN);
    await user.type(screen.getByLabelText('Kullanıcı adı'), 'zed');
    await user.type(screen.getByLabelText('Parola'), 'some password');
    await user.click(screen.getByRole('button', { name: 'Giriş yap' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(message);
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(SIGN_IN);
  });

  it('checks for empty fields before contacting the server', async () => {
    const api = fakeServer({ signedIn: false });
    const { user } = renderApp('/sign-in');
    await findHeading(SIGN_IN);
    await user.click(screen.getByRole('button', { name: 'Giriş yap' }));
    expect(screen.getAllByText('Bu alan zorunlu.')).toHaveLength(2);
    expect(screen.getByLabelText('Kullanıcı adı')).toHaveFocus();
    expect(api.to('POST', '/auth/prelogin')).toHaveLength(0);
  });
});

describe('route protection', () => {
  it('sends a signed-out visitor of any page to sign-in', async () => {
    const api = fakeServer({ signedIn: false });
    renderApp('/devices');
    await findHeading(SIGN_IN);
    expect(window.location.pathname).toBe('/sign-in');
    expect(api.to('GET', '/admin/devices')).toHaveLength(0);
  });

  it('goes to sign-in when the session ends mid-session, then back to the page', async () => {
    const api = fakeServer();
    const { user } = renderApp('/');
    await findHeading('Genel bakış');

    api.on('GET', '/admin/users', error(401, 'unauthorized'));
    const nav = screen.getByRole('navigation', { name: 'Ana menü' });
    await user.click(within(nav).getByRole('link', { name: 'Kullanıcılar' }));

    await findHeading(SIGN_IN);
    expect(window.location.pathname).toBe('/sign-in');
    expect(screen.getByText('Oturumun sona erdi. Tekrar giriş yap.')).toBeInTheDocument();

    api.on('GET', '/admin/users', { body: { users: [ADMIN] } }).on('POST', '/auth/login', { body: { session: SESSION } });
    await user.type(screen.getByLabelText('Kullanıcı adı'), 'ada');
    await user.type(screen.getByLabelText('Parola'), 'a strong password');
    await user.click(screen.getByRole('button', { name: 'Giriş yap' }));
    await findHeading('Kullanıcılar');
    expect(window.location.pathname).toBe('/users');
  });

  it('signs out from the navigation', async () => {
    const api = fakeServer();
    const { user } = renderApp('/settings');
    await findHeading('Ayarlar');
    const rail = screen.getByRole('complementary');
    await user.click(within(rail).getByRole('button', { name: 'Çıkış yap' }));
    await findHeading(SIGN_IN);
    expect(api.to('POST', '/auth/logout')).toHaveLength(1);
    expect(screen.getByText('Çıkış yaptın.')).toBeInTheDocument();
  });
});

describe('first-run setup', () => {
  it('creates the administrator with a new password setup, then signs in with the same key', async () => {
    const api = fakeServer({ signedIn: false })
      .on('GET', '/setup', { body: { setupRequired: true } })
      .on('POST', '/setup', { status: 201, body: { user: ADMIN } })
      .on('POST', '/auth/login', { body: { session: SESSION } });
    const { user } = renderApp('/');

    await findHeading('ZUMROS TV’yi kur');
    expect(window.location.pathname).toBe('/setup');
    await user.type(screen.getByLabelText('Kurulum anahtarı'), 'bootstrap-token-of-at-least-32-characters');
    await user.type(screen.getByLabelText('Kullanıcı adı'), 'Ada');
    await user.type(screen.getByLabelText('Görünen ad'), ' Ada ');
    await user.type(screen.getByLabelText('Parola'), 'first admin password');
    await user.type(screen.getByLabelText('Parola (tekrar)'), 'first admin password');
    await user.click(screen.getByRole('button', { name: 'Yönetici hesabını oluştur' }));

    await findHeading('Genel bakış');
    const body = api.last('POST', '/setup').body as {
      password: { salt: string; iterations: number; authKey: string };
    };
    expect(body).toEqual({
      bootstrapToken: 'bootstrap-token-of-at-least-32-characters',
      username: 'ada',
      displayName: 'Ada',
      password: { salt: expect.any(String), iterations: 600_000, authKey: expect.any(String) },
    });
    expect(Buffer.from(body.password.salt, 'base64')).toHaveLength(16);
    expect(body.password.authKey).toBe(nodeAuthKey('first admin password', body.password.salt, 600_000));
    expect(api.last('POST', '/auth/login').body).toMatchObject({
      username: 'ada',
      authKey: body.password.authKey,
      client: 'web',
    });
    expect(screen.getByText(/BOOTSTRAP_TOKEN gizli anahtarını sunucudan sil/)).toBeInTheDocument();
  });

  it('marks a wrong setup token and does not sign in', async () => {
    const api = fakeServer({ signedIn: false })
      .on('GET', '/setup', { body: { setupRequired: true } })
      .on('POST', '/setup', error(401, 'invalid_credentials'));
    const { user } = renderApp('/setup');

    await findHeading('ZUMROS TV’yi kur');
    await user.type(screen.getByLabelText('Kurulum anahtarı'), 'wrong');
    await user.type(screen.getByLabelText('Kullanıcı adı'), 'ada');
    await user.type(screen.getByLabelText('Görünen ad'), 'Ada');
    await user.type(screen.getByLabelText('Parola'), 'first admin password');
    await user.type(screen.getByLabelText('Parola (tekrar)'), 'first admin password');
    await user.click(screen.getByRole('button', { name: 'Yönetici hesabını oluştur' }));

    expect(await screen.findByText('Bu kurulum anahtarı yanlış.')).toBeInTheDocument();
    expect(screen.getByLabelText('Kurulum anahtarı')).toHaveAttribute('aria-invalid', 'true');
    expect(api.to('POST', '/auth/login')).toHaveLength(0);
  });

  it('checks the password pair before deriving anything', async () => {
    const api = fakeServer({ signedIn: false }).on('GET', '/setup', { body: { setupRequired: true } });
    const { user } = renderApp('/setup');
    await findHeading('ZUMROS TV’yi kur');
    await user.type(screen.getByLabelText('Kurulum anahtarı'), 'token');
    await user.type(screen.getByLabelText('Kullanıcı adı'), 'ada');
    await user.type(screen.getByLabelText('Görünen ad'), 'Ada');
    await user.type(screen.getByLabelText('Parola'), 'short');
    await user.click(screen.getByRole('button', { name: 'Yönetici hesabını oluştur' }));
    expect(screen.getByText('En az 10 karakter kullan.')).toBeInTheDocument();
    expect(api.to('POST', '/setup')).toHaveLength(0);
  });

  it('says so when setup is already done', async () => {
    fakeServer({ signedIn: false });
    renderApp('/setup');
    expect(await screen.findByText('Kurulum zaten tamamlanmış.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Giriş sayfasına git' })).toHaveAttribute('href', '/sign-in');
  });
});

describe('accept invite', () => {
  it('takes the code from the link, removes it from the address bar and sets the password', async () => {
    const api = fakeServer({ signedIn: false }).on('POST', '/auth/accept-invite', { body: { username: 'zed' } });
    const length = window.history.length;
    const { user } = renderApp('/invite?code=7kq4-mz2p');

    await findHeading('Parolanı belirle');
    expect(window.location.pathname).toBe('/invite');
    expect(window.location.search).toBe('');
    expect(window.location.href).not.toContain('7kq4');
    expect(window.history.length).toBe(length);
    expect(screen.getByLabelText('Davet kodu')).toHaveValue('7KQ4-MZ2P');

    await user.type(screen.getByLabelText('Yeni parola'), 'my new password');
    await user.type(screen.getByLabelText('Yeni parola (tekrar)'), 'my new password');
    await user.click(screen.getByRole('button', { name: 'Parolayı belirle' }));

    await findHeading('Parolan belirlendi');
    expect(screen.getByText(/“zed” olarak giriş yap/)).toBeInTheDocument();
    const body = api.last('POST', '/auth/accept-invite').body as {
      code: string;
      password: { salt: string; iterations: number; authKey: string };
    };
    expect(body.code).toBe('7KQ4-MZ2P');
    expect(body.password.iterations).toBe(600_000);
    expect(body.password.authKey).toBe(nodeAuthKey('my new password', body.password.salt, 600_000));
    // A non-admin has no panel access: accepting an invite signs nobody in.
    expect(api.to('POST', '/auth/login')).toHaveLength(0);
  });

  it('explains a wrong or expired code', async () => {
    fakeServer({ signedIn: false }).on('POST', '/auth/accept-invite', error(401, 'invalid_credentials'));
    const { user } = renderApp('/invite');
    await findHeading('Parolanı belirle');
    await user.type(screen.getByLabelText('Davet kodu'), 'abcd efgh');
    await user.type(screen.getByLabelText('Yeni parola'), 'my new password');
    await user.type(screen.getByLabelText('Yeni parola (tekrar)'), 'my new password');
    await user.click(screen.getByRole('button', { name: 'Parolayı belirle' }));
    expect(await screen.findByText(/yanlış, kullanılmış ya da süresi dolmuş/)).toBeInTheDocument();
  });

  it('rejects a malformed code without a request', async () => {
    const api = fakeServer({ signedIn: false });
    const { user } = renderApp('/invite');
    await findHeading('Parolanı belirle');
    await user.type(screen.getByLabelText('Davet kodu'), 'OOPS-1234');
    await user.type(screen.getByLabelText('Yeni parola'), 'my new password');
    await user.type(screen.getByLabelText('Yeni parola (tekrar)'), 'my new password');
    await user.click(screen.getByRole('button', { name: 'Parolayı belirle' }));
    expect(screen.getByText(/Kodlar 8 karakterdir/)).toBeInTheDocument();
    expect(api.to('POST', '/auth/accept-invite')).toHaveLength(0);
  });
});
