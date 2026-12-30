import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { error } from './fakeApi';
import { ADMIN, fakeServer, M3U_SOURCE, NOW, VIEWER, XTREAM_SOURCE } from './fixtures';
import { findHeading, renderApp } from './render';

const created = (name: string) => ({ status: 201, body: { source: { ...M3U_SOURCE, id: 's-new', name } } });

describe('add source', () => {
  it('sends an M3U source exactly as the contract says, with nothing about other accounts', async () => {
    const api = fakeServer().on('POST', '/me/sources', created('News'));
    const { user } = renderApp('/sources/new');

    await findHeading('Kaynak ekle');
    expect(screen.queryByText(/Zed/)).not.toBeInTheDocument();
    expect(screen.getByText(/kullanma yetkin olan/)).toBeInTheDocument();
    expect(screen.getByText(/bir daha gösterilmez/)).toBeInTheDocument();

    await user.type(screen.getByLabelText('Ad'), 'News');
    await user.type(screen.getByLabelText('Oynatma listesi adresi'), 'https://example.com/news.m3u8');
    await user.click(screen.getByRole('button', { name: 'Kaynak ekle' }));

    await findHeading('Kaynaklarım');
    const request = api.last('POST', '/me/sources');
    expect(request.body).toEqual({
      name: 'News',
      kind: 'm3u',
      m3u: { url: 'https://example.com/news.m3u8' },
      enabled: true,
    });
    expect(request.headers.get('X-Zumros-Csrf')).toBe('1');
    expect(await screen.findByText('News eklendi.')).toBeInTheDocument();
  });

  it('sends an Xtream source with only the xtream object', async () => {
    const api = fakeServer().on('POST', '/me/sources', created('Provider 2'));
    const { user } = renderApp('/sources/new');

    await findHeading('Kaynak ekle');
    await user.click(screen.getByRole('radio', { name: /Xtream Codes/ }));
    await user.type(screen.getByLabelText('Ad'), 'Provider 2');
    await user.type(screen.getByLabelText('Sunucu adresi'), 'http://tv.example.com:8080/');
    await user.type(screen.getByLabelText('Kullanıcı adı'), 'demo');
    const password = screen.getByLabelText('Parola');
    expect(password).toHaveAttribute('type', 'password');
    await user.type(password, 'secret-pass');
    await user.click(screen.getByRole('button', { name: 'Parolayı göster' }));
    expect(password).toHaveAttribute('type', 'text');
    await user.click(screen.getByRole('button', { name: 'Kaynak ekle' }));

    await findHeading('Kaynaklarım');
    expect(api.last('POST', '/me/sources').body).toEqual({
      name: 'Provider 2',
      kind: 'xtream',
      xtream: { server: 'http://tv.example.com:8080', username: 'demo', password: 'secret-pass' },
      enabled: true,
    });
  });

  it('checks fields like the server before sending', async () => {
    const api = fakeServer();
    const { user } = renderApp('/sources/new');
    await findHeading('Kaynak ekle');
    await user.type(screen.getByLabelText('Oynatma listesi adresi'), 'example.com/list.m3u');
    await user.click(screen.getByRole('button', { name: 'Kaynak ekle' }));

    expect(screen.getByText('Bu alan zorunlu.')).toBeInTheDocument();
    expect(screen.getByText(/ile başlayan tam bir adres gir/)).toBeInTheDocument();
    expect(screen.getByLabelText('Ad')).toHaveFocus();
    expect(api.to('POST', '/me/sources')).toHaveLength(0);
  });

  it('puts the server’s validation errors on the fields', async () => {
    fakeServer().on('POST', '/me/sources', error(400, 'validation_failed', { fields: { 'm3u.url': 'invalid' } }));
    const { user } = renderApp('/sources/new');
    await findHeading('Kaynak ekle');
    await user.type(screen.getByLabelText('Ad'), 'News');
    await user.type(screen.getByLabelText('Oynatma listesi adresi'), 'https://example.com/x.m3u');
    await user.click(screen.getByRole('button', { name: 'Kaynak ekle' }));

    expect(await screen.findByText('Geçerli değil.')).toBeInTheDocument();
    expect(screen.getByLabelText('Oynatma listesi adresi')).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByRole('alert')).toHaveTextContent('Bazı alanların düzeltilmesi gerekiyor.');
  });
});

describe('edit source', () => {
  it('sends only the credential fields that were typed in, never the others', async () => {
    const api = fakeServer().on('PATCH', '/me/sources/:id', (req) => ({
      body: { source: { ...XTREAM_SOURCE, ...(req.body as object), version: 2 } },
    }));
    const { user } = renderApp('/sources/s-provider');

    await findHeading('Provider');
    const password = screen.getByLabelText('Parola');
    expect(password).toHaveValue('');
    expect(password).toHaveAttribute('placeholder', 'değişmedi');
    expect(screen.getByLabelText('Sunucu adresi')).toHaveAttribute('placeholder', 'değişmedi');
    expect(screen.getByText('tv.example.com:8080')).toBeInTheDocument();

    await user.type(password, 'new-secret');
    await user.click(screen.getByRole('button', { name: 'Değişiklikleri kaydet' }));
    await screen.findByText('Provider kaydedildi.');
    expect(api.last('PATCH', '/me/sources/s-provider').body).toEqual({ xtream: { password: 'new-secret' } });
    expect(password).toHaveValue('');

    const name = screen.getByLabelText('Ad');
    await user.clear(name);
    await user.type(name, 'Provider HD');
    // A saved password never goes to a server it was not entered for.
    await user.type(screen.getByLabelText('Sunucu adresi'), 'https://tv.example.com/');
    await user.click(screen.getByRole('button', { name: 'Değişiklikleri kaydet' }));
    expect(screen.getByText('Yeni bir sunucu için kullanıcı adını ve parolayı da yeniden yaz.')).toBeInTheDocument();
    expect(api.to('PATCH', '/me/sources/s-provider')).toHaveLength(1);
    await user.type(screen.getByLabelText('Kullanıcı adı'), 'demo2');
    await user.type(password, 'other-secret');
    await user.click(screen.getByRole('button', { name: 'Değişiklikleri kaydet' }));
    await waitFor(() => expect(api.to('PATCH', '/me/sources/s-provider')).toHaveLength(2));
    expect(api.last('PATCH', '/me/sources/s-provider').body).toEqual({
      name: 'Provider HD',
      xtream: { server: 'https://tv.example.com', username: 'demo2', password: 'other-secret' },
    });
  });

  it('replaces an M3U address as a whole', async () => {
    const api = fakeServer().on('PATCH', '/me/sources/:id', { body: { source: M3U_SOURCE } });
    const { user } = renderApp('/sources/s-home');

    await findHeading('Home playlist');
    await user.type(screen.getByLabelText('Oynatma listesi adresi'), 'https://example.com/new.m3u8');
    await user.click(screen.getByRole('button', { name: 'Değişiklikleri kaydet' }));
    await waitFor(() => expect(api.to('PATCH', '/me/sources/s-home')).toHaveLength(1));
    expect(api.last('PATCH', '/me/sources/s-home').body).toEqual({ m3u: { url: 'https://example.com/new.m3u8' } });
  });

  it('says so when nothing changed', async () => {
    const api = fakeServer();
    const { user } = renderApp('/sources/s-home');
    await findHeading('Home playlist');
    await user.click(screen.getByRole('button', { name: 'Değişiklikleri kaydet' }));
    expect(await screen.findByText('Kaydedilecek değişiklik yok.')).toBeInTheDocument();
    expect(api.requests.filter((r) => r.method !== 'GET')).toHaveLength(0);
  });

  it('shows the health that devices reported', async () => {
    fakeServer();
    renderApp('/sources/s-home');
    await findHeading('Home playlist');
    expect(screen.getByText('1.200')).toBeInTheDocument();
    expect(screen.getByText('http_403')).toBeInTheDocument();
    expect(screen.getByText('Sunucu HTTP 403 ile cevap verdi.')).toBeInTheDocument();
  });
});

describe('sources list', () => {
  it('asks before deleting, and deletes only after confirmation', async () => {
    const api = fakeServer().on('DELETE', '/me/sources/:id', { status: 204 });
    const { user } = renderApp('/sources');

    await findHeading('Kaynaklarım');
    const deleteButton = await screen.findByRole('button', { name: 'Sil: Home playlist' });
    await user.click(deleteButton);
    let dialog = screen.getByRole('alertdialog', { name: 'Home playlist silinsin mi?' });
    expect(within(dialog).getByText(/geri alınamaz/)).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Vazgeç' })).toHaveFocus();

    await user.keyboard('{Escape}');
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
    expect(deleteButton).toHaveFocus();
    await user.click(deleteButton);
    dialog = screen.getByRole('alertdialog');
    await user.click(within(dialog).getByRole('button', { name: 'Vazgeç' }));
    expect(api.to('DELETE', '/me/sources/s-home')).toHaveLength(0);

    await user.click(deleteButton);
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Kaynağı sil' }));

    expect(await screen.findByText('Home playlist silindi.')).toBeInTheDocument();
    expect(api.to('DELETE', '/me/sources/s-home')).toHaveLength(1);
    expect(screen.queryByRole('link', { name: 'Home playlist' })).not.toBeInTheDocument();
  });

  it('keeps focus inside the confirmation dialog', async () => {
    fakeServer();
    const { user } = renderApp('/sources');
    await user.click(await screen.findByRole('button', { name: 'Sil: Provider' }));
    const dialog = screen.getByRole('alertdialog');
    const buttons = within(dialog).getAllByRole('button');
    for (let i = 0; i < buttons.length + 1; i++) {
      await user.tab();
      expect(dialog).toContainElement(document.activeElement as HTMLElement);
    }
  });

  it('tests connectivity and explains the outcome and its limits', async () => {
    const api = fakeServer().on('POST', '/me/sources/:id/test', {
      body: { result: { at: NOW, outcome: 'timeout', latencyMs: 8000 } },
    });
    const { user } = renderApp('/sources');

    await user.click(await screen.findByRole('button', { name: 'Bağlantıyı test et: Home playlist' }));
    expect(await screen.findByText('Test başarısız: Zaman aşımı')).toBeInTheDocument();
    expect(screen.getByText('Sunucu 8 saniye içinde cevap vermedi.')).toBeInTheDocument();
    expect(screen.getByText(/senin TV’nden değil Cloudflare’in ağından çalışır/)).toBeInTheDocument();
    expect(api.to('POST', '/me/sources/s-home/test')).toHaveLength(1);
  });

  it('shows how long to wait when tests are rate limited', async () => {
    fakeServer().on('POST', '/me/sources/:id/test', error(429, 'rate_limited', {}, { 'Retry-After': '120' }));
    const { user } = renderApp('/sources');
    await user.click(await screen.findByRole('button', { name: 'Bağlantıyı test et: Provider' }));
    expect(await screen.findByText('Çok fazla deneme. 2 dakika sonra tekrar dene.')).toBeInTheDocument();
  });

  it('reorders with PATCH position, numbering from zero', async () => {
    const api = fakeServer().on('PATCH', '/me/sources/:id', (req, { id }) => ({
      body: { source: { ...(id === 's-home' ? M3U_SOURCE : XTREAM_SOURCE), ...(req.body as object) } },
    }));
    const { user } = renderApp('/sources');

    expect(await screen.findByRole('button', { name: 'Home playlist kaynağını yukarı taşı' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Provider kaynağını yukarı taşı' }));

    await screen.findByText('Provider taşındı.');
    expect(api.last('PATCH', '/me/sources/s-provider').body).toEqual({ position: 0 });
    expect(api.last('PATCH', '/me/sources/s-home').body).toEqual({ position: 1 });
    const names = screen.getAllByRole('heading', { level: 2 }).map((h) => h.textContent);
    expect(names).toEqual(['Provider', 'Home playlist']);
    expect(screen.getByRole('button', { name: 'Provider kaynağını aşağı taşı' })).toHaveFocus();
  });

  it('enables, disables and asks devices to reload', async () => {
    const api = fakeServer()
      .on('PATCH', '/me/sources/:id', (req) => ({ body: { source: { ...M3U_SOURCE, ...(req.body as object) } } }))
      .on('POST', '/me/sources/:id/refresh', { body: { source: { ...M3U_SOURCE, version: 4 } } });
    const { user } = renderApp('/sources');

    const toggle = await screen.findByRole('switch', { name: 'Home playlist etkin' });
    expect(toggle).toHaveAttribute('aria-checked', 'true');
    await user.click(toggle);
    expect(await screen.findByText(/Home playlist devre dışı/)).toBeInTheDocument();
    expect(api.last('PATCH', '/me/sources/s-home').body).toEqual({ enabled: false });
    expect(screen.getByRole('switch', { name: 'Home playlist etkin' })).toHaveAttribute('aria-checked', 'false');

    await user.click(screen.getByRole('button', { name: 'Cihazlarda yenile: Home playlist' }));
    expect(await screen.findByText(/Home playlist kaynağını yeniden indirecek/)).toBeInTheDocument();
    expect(api.to('POST', '/me/sources/s-home/refresh')).toHaveLength(1);
    expect(screen.getByText('Sürüm 4')).toBeInTheDocument();
  });

  it('shows an empty state with a way to add the first source', async () => {
    fakeServer().on('GET', '/me/sources', { body: { sources: [], shared: [] } });
    renderApp('/sources');
    expect(await screen.findByText('Henüz kaynak yok')).toBeInTheDocument();
    expect(screen.getAllByRole('link', { name: 'Kaynak ekle' }).length).toBeGreaterThan(0);
  });
});

describe('sources from before they had owners', () => {
  const OLD = { ...M3U_SOURCE, id: 's-old', name: 'Old shared list', accessUserIds: [VIEWER.id] };

  it('hands one to an account, and says why it cannot yet', async () => {
    const api = fakeServer()
      .on('GET', '/admin/sources', { body: { sources: [OLD], owned: [] } })
      .on('POST', '/admin/sources/:id/owner', error(409, 'own_source_missing', { userIds: ['u-other'] }));
    const { user } = renderApp('/sources');

    expect(await screen.findByText('Old shared list')).toBeInTheDocument();
    expect(screen.getByText('Zed: kendi kaynağı yok')).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText('Kimin olsun?'), VIEWER.id);
    await user.click(screen.getByRole('button', { name: 'Bu hesaba ver' }));
    const dialog = screen.getByRole('alertdialog', { name: 'Old shared list, Zed hesabına verilsin mi?' });
    await user.click(within(dialog).getByRole('button', { name: 'Bu hesaba ver' }));
    expect(await within(dialog).findByText(/önce kendi kaynağını eklemesi gerekiyor/)).toBeInTheDocument();
    expect(api.last('POST', '/admin/sources/s-old/owner').body).toEqual({ ownerId: VIEWER.id });

    api
      .on('POST', '/admin/sources/:id/owner', { body: { moved: true } })
      .on('GET', '/admin/sources', { body: { sources: [], owned: [] } });
    await user.click(within(dialog).getByRole('button', { name: 'Bu hesaba ver' }));
    expect(await screen.findByText('Old shared list artık yalnızca Zed hesabının.')).toBeInTheDocument();
    expect(screen.queryByText('Eski ortak kaynaklar')).not.toBeInTheDocument();
  });

  it('offers one that nobody plays to the administrator only', async () => {
    fakeServer().on('GET', '/admin/sources', { body: { sources: [{ ...OLD, accessUserIds: [] }], owned: [] } });
    renderApp('/sources');
    expect(await screen.findByText('Old shared list')).toBeInTheDocument();
    expect(screen.getByText('Kimse')).toBeInTheDocument();
    const options = within(screen.getByLabelText('Kimin olsun?')).getAllByRole('option');
    expect(options.map((o) => o.getAttribute('value'))).toEqual(['', ADMIN.id]);
  });

  it('tells an account that still plays one, without its address', async () => {
    fakeServer({ role: 'user' }).on('GET', '/me/sources', {
      body: { sources: [], shared: [{ id: 's-old', name: 'Old shared list', enabled: true }] },
    });
    renderApp('/watch/sources');
    await findHeading('Kaynaklarım');
    expect(await screen.findByText(/Old shared list/)).toBeInTheDocument();
    expect(screen.queryByText('Eski ortak kaynaklar')).not.toBeInTheDocument();
  });
});
