import { screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { error } from './fakeApi';
import { VIEWER } from './data';
import { auditEntry, event, fakeServer, KDF, SESSION } from './fixtures';
import { findHeading, nodeAuthKey, renderApp } from './render';

describe('devices', () => {
  it('marks this browser, filters by state and revokes after confirmation', async () => {
    const api = fakeServer().on('POST', '/admin/devices/:id/revoke', { status: 204 });
    const { user } = renderApp('/devices');

    await findHeading('Cihazlar');
    // The heading is on screen before the page asks for its devices; the row is not.
    const row = (await screen.findByText('Firefox on Linux')).closest('tr') as HTMLElement;
    expect(api.last('GET', '/admin/devices').query.get('includeRevoked')).toBe('true');
    expect(within(row).getByText('Bu tarayıcı')).toBeInTheDocument();
    expect(screen.queryByText('Old phone')).not.toBeInTheDocument();

    await user.click(screen.getByRole('radio', { name: /İptal edilen/ }));
    expect(screen.getByText('Old phone')).toBeInTheDocument();
    await user.click(screen.getByRole('radio', { name: /Etkin/ }));

    await user.click(screen.getByRole('button', { name: 'Oturumu iptal et: Living room TV' }));
    const dialog = screen.getByRole('alertdialog', { name: 'Living room TV cihazının oturumu iptal edilsin mi?' });
    await user.click(within(dialog).getByRole('button', { name: 'Cihazın oturumunu iptal et' }));

    expect(await screen.findByText('Living room TV cihazından çıkış yapıldı.')).toBeInTheDocument();
    expect(api.to('POST', '/admin/devices/d-tv/revoke')).toHaveLength(1);
    expect(screen.queryByRole('button', { name: 'Oturumu iptal et: Living room TV' })).not.toBeInTheDocument();
  });

  it('signs the panel out when its own session is revoked', async () => {
    fakeServer().on('POST', '/admin/devices/:id/revoke', { status: 204 });
    const { user } = renderApp('/devices');
    await user.click(await screen.findByRole('button', { name: 'Oturumu iptal et: Firefox on Linux' }));
    const dialog = screen.getByRole('alertdialog');
    expect(within(dialog).getByText(/şu anda kullandığın tarayıcı/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Cihazın oturumunu iptal et' }));
    await findHeading('ZUMROS TV hesabınla gir');
  });
});

describe('pairing a TV', () => {
  it('sends the typed code with the chosen account and says the TV opens by itself', async () => {
    const api = fakeServer().on('POST', '/admin/pairings', {
      body: { device: { name: 'Bedroom TV', platform: 'android-tv' }, user: { id: VIEWER.id, username: VIEWER.username, displayName: VIEWER.displayName } },
    });
    const { user } = renderApp('/devices');

    await findHeading('Cihazlar');
    const card = (await screen.findByRole('heading', { name: 'TV eşleştir' })).closest('section') as HTMLElement;
    expect(within(card).getByRole('combobox', { name: 'Hesap' })).toHaveValue(VIEWER.id);
    await user.type(within(card).getByRole('textbox', { name: /TV’de görünen kod/ }), 'abcd efgh');
    await user.click(within(card).getByRole('button', { name: 'TV’yi eşleştir' }));

    expect(await within(card).findByText(`Bedroom TV, ${VIEWER.displayName} hesabıyla eşleştirildi. Birkaç saniye içinde açılır.`)).toBeInTheDocument();
    expect(api.last('POST', '/admin/pairings').body).toEqual({ code: 'ABCD-EFGH', userId: VIEWER.id });
    expect(within(card).getByRole('textbox', { name: /TV’de görünen kod/ })).toHaveValue('');
  });

  it('explains a code no TV is waiting with, and refuses an incomplete one without asking', async () => {
    const api = fakeServer().on('POST', '/admin/pairings', error(404, 'pairing_not_found'));
    const { user } = renderApp('/devices');
    const card = (await screen.findByRole('heading', { name: 'TV eşleştir' })).closest('section') as HTMLElement;
    const field = within(card).getByRole('textbox', { name: /TV’de görünen kod/ });

    await user.type(field, 'ABC');
    await user.click(within(card).getByRole('button', { name: 'TV’yi eşleştir' }));
    expect(await within(card).findByText('TV’nin gösterdiği sekiz karakteri yaz.')).toBeInTheDocument();
    expect(api.to('POST', '/admin/pairings')).toHaveLength(0);

    await user.clear(field);
    await user.type(field, 'ABCD-EFGH');
    await user.click(within(card).getByRole('button', { name: 'TV’yi eşleştir' }));
    expect(await within(card).findByText(/Bu kodla bekleyen bir TV yok/)).toBeInTheDocument();
  });
});

describe('diagnostics', () => {
  it('loads older reports with the nextBefore cursor and filters by type', async () => {
    const api = fakeServer().on('GET', '/admin/diagnostics', (req) =>
      req.query.get('before') === 'cursor-1'
        ? { body: { events: [event('e3', { code: 'video_frozen', detail: 'Third report' })], nextBefore: null } }
        : {
            body: {
              events: [event('e1', { detail: 'First report' }), event('e2', { kind: 'playlist_error', code: 'http_404', detail: 'Second report' })],
              nextBefore: 'cursor-1',
            },
          },
    );
    const { user } = renderApp('/diagnostics');

    await findHeading('Tanılama');
    expect(await screen.findByText('First report')).toBeInTheDocument();
    expect(screen.getAllByText(/Sunucunun cevap vermesi çok uzun sürdü/).length).toBeGreaterThan(0);
    expect(screen.getByText(/Sunucu HTTP 404 ile cevap verdi/)).toBeInTheDocument();
    expect(screen.getAllByText('Home playlist').length).toBeGreaterThan(0);

    await user.click(screen.getByRole('button', { name: 'Daha fazla yükle' }));
    expect(await screen.findByText('Third report')).toBeInTheDocument();
    expect(screen.getByText('First report')).toBeInTheDocument();
    const more = api.last('GET', '/admin/diagnostics').query;
    expect(more.get('before')).toBe('cursor-1');
    expect(more.get('limit')).toBe('50');
    expect(screen.queryByRole('button', { name: 'Daha fazla yükle' })).not.toBeInTheDocument();
    expect(screen.getByText('Hepsi bu kadar.')).toHaveFocus();

    await user.selectOptions(screen.getByLabelText('Rapor türü'), 'playlist_error');
    await screen.findByText('Second report');
    const filtered = api.last('GET', '/admin/diagnostics').query;
    expect(filtered.get('kind')).toBe('playlist_error');
    expect(filtered.get('before')).toBeNull();
  });

  it('shows an empty state', async () => {
    fakeServer().on('GET', '/admin/diagnostics', { body: { events: [], nextBefore: null } });
    renderApp('/diagnostics');
    expect(await screen.findByText('Rapor yok')).toBeInTheDocument();
  });
});

describe('audit history', () => {
  it('says that a restore was the server\'s own doing', async () => {
    const restore = auditEntry('a1', { action: 'database.restore', actor: null, targetType: 'database', detail: { from: 'demo-backup' } });
    fakeServer().on('GET', '/admin/audit', { body: { entries: [restore], nextBefore: null } });
    renderApp('/audit');
    expect(await screen.findByText('Veritabanı yedekten geri yüklendi')).toBeInTheDocument();
    expect(screen.getByText('Sunucu')).toBeInTheDocument();
    expect(screen.queryByText('Giriş yapılmamış')).not.toBeInTheDocument();
  });

  it('labels actions in words and loads more with the cursor', async () => {
    const api = fakeServer().on('GET', '/admin/audit', (req) =>
      req.query.get('before') === 'a-cursor'
        ? { body: { entries: [auditEntry('a3', { action: 'auth.login_failed', actor: null, targetType: null, detail: null })], nextBefore: null } }
        : {
            body: {
              entries: [auditEntry('a1'), auditEntry('a2', { action: 'device.revoke', targetType: 'device', detail: {} })],
              nextBefore: 'a-cursor',
            },
          },
    );
    const { user } = renderApp('/audit');

    await findHeading('İşlem geçmişi');
    expect(await screen.findByText('Kaynak ekledi')).toBeInTheDocument();
    expect(screen.getByText('Bir cihazın oturumunu iptal etti')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Daha fazla yükle' }));
    expect(await screen.findByText('Giriş başarısız')).toBeInTheDocument();
    expect(screen.getByText('Giriş yapılmamış')).toBeInTheDocument();
    expect(api.last('GET', '/admin/audit').query.get('before')).toBe('a-cursor');
  });
});

describe('settings', () => {
  it('changes the password: current key from prelogin, new key with a fresh salt', async () => {
    const api = fakeServer().on('POST', '/me/password', { status: 204 });
    const { user } = renderApp('/settings');

    await findHeading('Ayarlar');
    await user.type(screen.getByLabelText('Mevcut parola'), 'old password 1');
    await user.type(screen.getByLabelText('Yeni parola'), 'new password 22');
    await user.type(screen.getByLabelText('Yeni parola (tekrar)'), 'new password 22');
    await user.click(screen.getByRole('button', { name: 'Parolayı değiştir' }));

    expect(await screen.findByText('Parolan değiştirildi.')).toBeInTheDocument();
    expect(api.last('POST', '/auth/prelogin').body).toEqual({ username: SESSION.user.username });
    const body = api.last('POST', '/me/password').body as {
      currentAuthKey: string;
      password: { salt: string; iterations: number; authKey: string };
    };
    expect(body.currentAuthKey).toBe(nodeAuthKey('old password 1', KDF.salt, KDF.iterations));
    expect(body.password.iterations).toBe(600_000);
    expect(Buffer.from(body.password.salt, 'base64')).toHaveLength(16);
    expect(body.password.authKey).toBe(nodeAuthKey('new password 22', body.password.salt, 600_000));
    expect(screen.getByLabelText('Mevcut parola')).toHaveValue('');
  });

  it('marks a wrong current password and stays signed in', async () => {
    fakeServer().on('POST', '/me/password', error(401, 'invalid_credentials'));
    const { user } = renderApp('/settings');
    await findHeading('Ayarlar');
    await user.type(screen.getByLabelText('Mevcut parola'), 'not my password');
    await user.type(screen.getByLabelText('Yeni parola'), 'new password 22');
    await user.type(screen.getByLabelText('Yeni parola (tekrar)'), 'new password 22');
    await user.click(screen.getByRole('button', { name: 'Parolayı değiştir' }));
    expect(await screen.findByText('Mevcut parola yanlış.')).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Ayarlar');
  });

  it('shows versions, and makes no sign-in code for the browser’s own account', async () => {
    fakeServer();
    renderApp('/settings');
    await findHeading('Ayarlar');
    expect(await screen.findByText('v1')).toBeInTheDocument();
    expect(screen.getByText('Sunucu saatiyle uyumlu')).toBeInTheDocument();
    expect(screen.getByText('0.1.0')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Giriş kodu oluştur' })).not.toBeInTheDocument();
  });
});

describe('dashboard', () => {
  it('shows counts, recent errors and recent activity, and creates a sign-in code for a chosen user', async () => {
    const api = fakeServer().on('POST', '/admin/users/:id/signin-codes', {
      status: 201,
      body: { code: 'QRST2345', expiresAt: Date.now() + 10 * 60_000 },
    });
    const { user } = renderApp('/');

    await findHeading('Genel bakış');
    expect(await screen.findByText('Devre dışı olan yok')).toBeInTheDocument();
    expect(screen.getByText('1 iptal edilmiş')).toBeInTheDocument();
    expect(screen.getByText('network_timeout')).toBeInTheDocument();
    expect(screen.getByText('Kaynak ekledi')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Kaynak ekle' })).toHaveAttribute('href', '/sources/new');

    await user.click(screen.getByRole('button', { name: 'Giriş kodu oluştur' }));
    const dialog = await screen.findByRole('dialog', { name: 'Giriş kodu' });
    expect(within(dialog).getByLabelText('Kullanıcı')).toHaveValue('u-viewer');
    await user.click(within(dialog).getByRole('button', { name: 'Giriş kodu oluştur' }));
    expect(await within(screen.getByRole('dialog')).findByTestId('revealed-code')).toHaveTextContent('QRST-2345');
    expect(api.to('POST', '/admin/users/u-viewer/signin-codes')).toHaveLength(1);
  });

  it('offers a retry when it cannot load', async () => {
    const api = fakeServer().on('GET', '/admin/dashboard', error(500, 'internal'));
    const { user } = renderApp('/');
    expect(await screen.findByText('Bu sayfa yüklenemedi.')).toBeInTheDocument();
    api.on('GET', '/admin/dashboard', { body: (await import('./fixtures')).DASHBOARD });
    await user.click(screen.getByRole('button', { name: 'Tekrar dene' }));
    expect(await screen.findByText('1 iptal edilmiş')).toBeInTheDocument();
  });
});

describe('navigation', () => {
  it('opens the menu, traps focus in it, and closes it on Escape', async () => {
    fakeServer();
    const { user } = renderApp('/');
    await findHeading('Genel bakış');
    const menuButton = screen.getByRole('button', { name: 'Menüyü aç' });
    await user.click(menuButton);
    const drawer = screen.getByRole('dialog', { name: 'Menü' });
    expect(within(drawer).getByRole('link', { name: 'Cihazlar' })).toBeInTheDocument();
    expect(drawer).toContainElement(document.activeElement as HTMLElement);
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('dialog', { name: 'Menü' })).not.toBeInTheDocument();
    expect(menuButton).toHaveFocus();

    await user.click(menuButton);
    await user.click(within(screen.getByRole('dialog', { name: 'Menü' })).getByRole('link', { name: 'Cihazlar' }));
    await findHeading('Cihazlar');
    expect(screen.queryByRole('dialog', { name: 'Menü' })).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 1 })).toHaveFocus();
  });

  it('shows a not-found page for unknown addresses', async () => {
    fakeServer();
    renderApp('/nowhere');
    await findHeading('Sayfa bulunamadı');
  });
});
