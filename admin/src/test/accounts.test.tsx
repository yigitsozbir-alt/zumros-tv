import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { DEVICES } from './data';
import { error, type FakeApi } from './fakeApi';
import { auditEntry, event, fakeServer, M3U_SOURCE, SESSION, VIEWER, XTREAM_SOURCE } from './fixtures';
import { findHeading, renderApp } from './render';

const BASE = `/admin/users/${VIEWER.id}/sources`;
const PAGE = `/users/${VIEWER.id}`;

/** The administrator's fake server, with one other account that has two sources. */
function withAccount(): FakeApi {
  return fakeServer()
    .on('GET', BASE, { body: { sources: [M3U_SOURCE, XTREAM_SOURCE], shared: [{ id: 's-old', name: 'Old list', enabled: true }] } })
    .on('GET', `${BASE}/:id`, (_req, { id }) => {
      const source = [M3U_SOURCE, XTREAM_SOURCE].find((s) => s.id === id);
      return source ? { body: { source } } : error(404, 'not_found');
    });
}

describe('an account the administrator opens', () => {
  it('is reached from the list, shows its sources and devices, and says that this is recorded', async () => {
    const gone = { ...DEVICES[1], id: 'd-gone', name: 'Sold TV', revokedAt: Date.now() - 1000 };
    const api = withAccount().on('GET', '/admin/devices', { body: { devices: [...DEVICES, gone] } });
    const { user } = renderApp('/users');
    await user.click(await screen.findByRole('link', { name: 'Hesabı aç: Zed' }));

    await findHeading('Zed');
    expect(window.location.pathname).toBe(PAGE);
    expect(screen.getByText(/işlem geçmişine yazılır/)).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Home playlist' })).toHaveAttribute('href', `${PAGE}/sources/s-home`);
    expect(screen.getByText(/Old list/)).toBeInTheDocument();
    // Its own devices, and nobody else's.
    expect(await screen.findByText('Living room TV')).toBeInTheDocument();
    expect(screen.queryByText('Firefox on Linux')).not.toBeInTheDocument();
    expect(screen.queryByText('Sold TV')).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Cihaz raporları' })).toHaveAttribute('href', `/diagnostics?userId=${VIEWER.id}`);
    expect(screen.getByRole('link', { name: 'Erişim kayıtları' })).toHaveAttribute('href', `/audit?userId=${VIEWER.id}`);
    expect(screen.getByRole('button', { name: 'Giriş kodu: Zed' })).toBeInTheDocument();
    expect(api.to('GET', '/me/sources')).toHaveLength(0);
  });

  it('changes that account’s sources and never the administrator’s own', async () => {
    const api = withAccount()
      .on('PATCH', `${BASE}/:id`, (req) => ({ body: { source: { ...M3U_SOURCE, ...(req.body as object) } } }))
      .on('POST', `${BASE}/:id/test`, { body: { result: { at: Date.now(), outcome: 'ok', httpStatus: 200, latencyMs: 5 } } })
      .on('POST', `${BASE}/:id/refresh`, { body: { source: M3U_SOURCE } })
      .on('DELETE', `${BASE}/:id`, { status: 204 });
    const { user } = renderApp(PAGE);
    await user.click(await screen.findByRole('button', { name: 'Bağlantıyı test et: Home playlist' }));
    expect(await screen.findByText('Test başarılı')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Cihazlarda yenile: Home playlist' }));
    await waitFor(() => expect(api.to('POST', `${BASE}/s-home/refresh`)).toHaveLength(1));
    await user.click(screen.getByRole('switch', { name: 'Home playlist etkin' }));
    await waitFor(() => expect(api.last('PATCH', `${BASE}/s-home`).body).toEqual({ enabled: false }));
    await user.click(screen.getByRole('button', { name: 'Sil: Provider' }));
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Kaynağı sil' }));
    expect(await screen.findByText('Provider silindi.')).toBeInTheDocument();
    expect(api.requests.filter((r) => r.path.startsWith('/me/sources'))).toEqual([]);
  });

  it('gets a new source under its own address, then its page is back', async () => {
    const api = withAccount().on('POST', BASE, { status: 201, body: { source: { ...M3U_SOURCE, id: 's-new', name: 'News' } } });
    const { user } = renderApp(PAGE);
    await user.click(await screen.findByRole('link', { name: 'Kaynak ekle' }));
    await findHeading('Kaynak ekle');
    expect(screen.getByText(/Yalnızca Zed hesabının cihazları oynatır/)).toBeInTheDocument();
    await user.type(screen.getByLabelText('Ad'), 'News');
    await user.type(screen.getByLabelText('Oynatma listesi adresi'), 'https://example.com/news.m3u8');
    await user.click(screen.getByRole('button', { name: 'Kaynak ekle' }));
    await findHeading('Zed');
    expect(api.last('POST', BASE).body).toMatchObject({ name: 'News', kind: 'm3u' });
    expect(api.to('POST', '/me/sources')).toHaveLength(0);
  });

  it('shows a stored address only when asked, and hides it again', async () => {
    const url = 'https://example.com/list.m3u?token=stored-token';
    const api = withAccount().on('POST', `${BASE}/s-home/reveal`, { body: { m3u: { url } } });
    const { user } = renderApp(`${PAGE}/sources/s-home`);
    await findHeading('Home playlist');
    expect(screen.getByText(/işlem geçmişine yazılır/)).toBeInTheDocument();
    expect(document.body.innerHTML).not.toContain('stored-token');
    expect(api.to('POST', `${BASE}/s-home/reveal`)).toHaveLength(0);

    await user.click(screen.getByRole('button', { name: 'Kayıtlı bilgileri göster' }));
    expect(await screen.findByLabelText('Kayıtlı oynatma listesi adresi')).toHaveValue(url);
    await user.click(screen.getByRole('button', { name: 'Gizle' }));
    expect(screen.queryByLabelText('Kayıtlı oynatma listesi adresi')).not.toBeInTheDocument();

    // Left and opened again: it has to be asked for again.
    await user.click(screen.getByRole('button', { name: 'Kayıtlı bilgileri göster' }));
    await screen.findByLabelText('Kayıtlı oynatma listesi adresi');
    await user.click(screen.getByRole('link', { name: 'Zed sayfasına dön' }));
    await findHeading('Zed');
    await user.click(await screen.findByRole('link', { name: 'Home playlist' }));
    await findHeading('Home playlist');
    expect(document.body.innerHTML).not.toContain('stored-token');
    expect(api.to('POST', `${BASE}/s-home/reveal`)).toHaveLength(2);
  });

  it('shows an Xtream account’s three stored values, and explains a refusal', async () => {
    withAccount()
      .on('POST', `${BASE}/s-provider/reveal`, {
        body: { xtream: { server: 'http://tv.example.com:8080', username: 'demo-user', password: 'demo-pass' } },
      })
      .once('POST', `${BASE}/s-provider/reveal`, error(429, 'rate_limited', {}, { 'Retry-After': '30' }));
    const { user } = renderApp(`${PAGE}/sources/s-provider`);
    await findHeading('Provider');
    await user.click(screen.getByRole('button', { name: 'Kayıtlı bilgileri göster' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/Çok fazla deneme/);
    await user.click(screen.getByRole('button', { name: 'Kayıtlı bilgileri göster' }));
    expect(await screen.findByLabelText('Kayıtlı sunucu adresi')).toHaveValue('http://tv.example.com:8080');
    expect(screen.getByLabelText('Kayıtlı kullanıcı adı')).toHaveValue('demo-user');
    expect(screen.getByLabelText('Kayıtlı parola')).toHaveValue('demo-pass');
  });

  it('says so when the account is not there', async () => {
    const api = withAccount();
    renderApp('/users/u-nobody');
    expect(await screen.findByText('Bu hesap yok. Silinmiş olabilir.')).toBeInTheDocument();
    expect(api.requests.some((r) => r.path.includes('u-nobody'))).toBe(false);
  });
});

describe('an account’s own source page', () => {
  it('has no way to show stored credentials, and says who can see them', async () => {
    fakeServer({ role: 'user' });
    renderApp('/watch/sources/s-home');
    await findHeading('Home playlist');
    expect(screen.queryByRole('button', { name: 'Kayıtlı bilgileri göster' })).not.toBeInTheDocument();
    expect(screen.getByText(/yalnızca yönetici görebilir/)).toBeInTheDocument();
  });

  it('tells its owner that the administrator can open it, and other accounts cannot', async () => {
    fakeServer({ role: 'user' });
    renderApp('/watch/sources');
    await findHeading('Kaynaklarım');
    expect(screen.getByText(/Diğer kullanıcılar göremez\. Yönetici gerektiğinde açabilir; her erişimi kayda geçer/)).toBeInTheDocument();
  });

  it('sends a normal account away from the administrator’s pages', async () => {
    const api = fakeServer({ role: 'user' });
    renderApp(PAGE);
    await findHeading('Watch Party');
    expect(api.requests.filter((r) => r.path.startsWith('/admin'))).toEqual([]);
  });
});

describe('what the administrator did in an account', () => {
  it('is in the history, by account', async () => {
    const api = fakeServer().on('GET', '/admin/audit', {
      body: {
        entries: [
          auditEntry('a1', { action: 'source.reveal', account: { userId: VIEWER.id, username: VIEWER.username } }),
          auditEntry('a2', { action: 'diagnostics.view', targetType: 'user', detail: null, account: { userId: VIEWER.id, username: VIEWER.username } }),
        ],
        nextBefore: null,
      },
    });
    const { user } = renderApp(`/audit?userId=${VIEWER.id}`);
    expect(await screen.findByText('Kaynağın kayıtlı bilgilerini gördü')).toBeInTheDocument();
    expect(screen.getByText('Cihaz raporlarını açtı')).toBeInTheDocument();
    expect(screen.getAllByText('@zed hesabında')).toHaveLength(2);
    expect(api.last('GET', '/admin/audit').query.get('userId')).toBe(VIEWER.id);

    await user.selectOptions(screen.getByLabelText('Erişilen hesap'), '');
    await waitFor(() => expect(api.last('GET', '/admin/audit').query.get('userId')).toBeNull());
  });

  it('includes reading its device reports, which then name its sources', async () => {
    const api = fakeServer().on('GET', '/admin/diagnostics', (req) => ({
      body: {
        events: [req.query.get('userId') === VIEWER.id ? event('e1', { sourceId: 's-theirs', sourceName: 'Zed’s list' }) : event('e1', { sourceId: undefined })],
        nextBefore: null,
      },
    }));
    const { user } = renderApp('/diagnostics');
    await screen.findByText('Living room TV');
    expect(screen.queryByText('Zed’s list')).not.toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText('Hesap'), VIEWER.id);
    expect(await screen.findByText('Zed’s list')).toBeInTheDocument();
    expect(api.last('GET', '/admin/diagnostics').query.get('userId')).toBe(VIEWER.id);
    expect(screen.getByText(/işlem geçmişine yazılır/)).toBeInTheDocument();
    // The list of one's own sources filters nothing here.
    expect(screen.queryByLabelText('Kaynak')).not.toBeInTheDocument();
  });
});

describe('signing in with a code', () => {
  it('opens the account the code is for', async () => {
    const api = fakeServer({ signedIn: false }).on('POST', '/auth/code-login', {
      body: { session: { ...SESSION, user: { ...VIEWER } } },
    });
    const { user } = renderApp('/sign-in');
    await user.click(await screen.findByRole('link', { name: 'Kodla gir' }));
    await findHeading('Kodla gir');
    await user.type(screen.getByLabelText('Giriş kodu'), 'abcd efgh');
    await user.click(screen.getByRole('button', { name: 'Giriş yap' }));
    await findHeading('Watch Party');
    const body = api.last('POST', '/auth/code-login').body as { code: string; client: string; device: { name: string } };
    expect(body).toMatchObject({ code: 'ABCD-EFGH', client: 'web' });
    expect(body.device.name).toBeTruthy();
  });

  it('checks the code first, and explains one that does not work', async () => {
    const api = fakeServer({ signedIn: false }).on('POST', '/auth/code-login', error(401, 'invalid_credentials'));
    const { user } = renderApp('/code');
    await findHeading('Kodla gir');
    await user.type(screen.getByLabelText('Giriş kodu'), 'abc');
    await user.click(screen.getByRole('button', { name: 'Giriş yap' }));
    expect(screen.getByText(/Kodlar 8 karakterdir/)).toBeInTheDocument();
    expect(api.to('POST', '/auth/code-login')).toHaveLength(0);
    await user.type(screen.getByLabelText('Giriş kodu'), 'defgh');
    await user.click(screen.getByRole('button', { name: 'Giriş yap' }));
    expect(await screen.findByText('Bu kod yanlış, kullanılmış ya da süresi dolmuş. Yeni bir kod oluştur.')).toBeInTheDocument();
  });

  it('warns when this browser is signed in already', async () => {
    fakeServer();
    renderApp('/code');
    expect(await screen.findByText(/Bu tarayıcıda @ada olarak giriş yaptın/)).toBeInTheDocument();
  });

  it('is offered with the code itself', async () => {
    fakeServer().on('POST', '/admin/users/:id/signin-codes', { status: 201, body: { code: 'ABCD-EFGH', expiresAt: Date.now() + 600_000 } });
    const { user } = renderApp('/users');
    await user.click(await screen.findByRole('button', { name: 'Giriş kodu: Zed' }));
    const dialog = screen.getByRole('dialog', { name: 'Giriş kodu' });
    expect(await within(dialog).findByText(/özel \(gizli\) sekme/)).toBeInTheDocument();
    expect(within(dialog).getByText(/TV eşleştir/)).toBeInTheDocument();
  });
});
