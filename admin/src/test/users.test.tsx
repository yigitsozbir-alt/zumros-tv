import { screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { error } from './fakeApi';
import { fakeServer, NOW, VIEWER } from './fixtures';
import { findHeading, renderApp } from './render';

const DAY = 24 * 3_600_000;

describe('users', () => {
  it('creates a user and shows the invite code and link only once', async () => {
    const api = fakeServer().on('POST', '/admin/users', {
      status: 201,
      body: {
        user: { ...VIEWER, id: 'u-kim', username: 'kim', displayName: 'Kim', hasPassword: false },
        invite: { code: '7KQ4MZ2P', expiresAt: NOW + 7 * DAY },
      },
    });
    const { user } = renderApp('/users');

    await findHeading('Kullanıcılar');
    await user.click(screen.getByRole('button', { name: 'Kullanıcı oluştur' }));
    let dialog = screen.getByRole('dialog', { name: 'Kullanıcı oluştur' });
    expect(within(dialog).getByLabelText('Rol')).toHaveValue('user');
    await user.type(within(dialog).getByLabelText('Kullanıcı adı'), 'Kim');
    await user.type(within(dialog).getByLabelText('Görünen ad'), 'Kim');
    await user.click(within(dialog).getByRole('button', { name: 'Kullanıcı oluştur' }));

    dialog = await screen.findByRole('dialog', { name: 'Davet kodu' });
    expect(api.last('POST', '/admin/users').body).toEqual({ username: 'kim', displayName: 'Kim', role: 'user' });
    expect(within(dialog).getByTestId('revealed-code')).toHaveTextContent('7KQ4-MZ2P');
    expect(within(dialog).getByLabelText('Davet bağlantısı')).toHaveValue(`${window.location.origin}/invite?code=7KQ4-MZ2P`);
    expect(within(dialog).getByText(/yalnızca bir kez gösterilir/)).toBeInTheDocument();
    expect(within(dialog).getByText(/Son geçerlilik/)).toBeInTheDocument();
    expect(api.to('GET', '/admin/users').length).toBe(2);

    await user.click(within(dialog).getByRole('button', { name: 'Tamam' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.queryByText('7KQ4-MZ2P')).not.toBeInTheDocument();
    expect(document.body.innerHTML).not.toContain('7KQ4');
  });

  it('explains the account limit', async () => {
    fakeServer().on('POST', '/admin/users', error(409, 'user_limit_reached'));
    const { user } = renderApp('/users');
    await findHeading('Kullanıcılar');
    await user.click(screen.getByRole('button', { name: 'Kullanıcı oluştur' }));
    const dialog = screen.getByRole('dialog', { name: 'Kullanıcı oluştur' });
    await user.type(within(dialog).getByLabelText('Kullanıcı adı'), 'kim');
    await user.type(within(dialog).getByLabelText('Görünen ad'), 'Kim');
    await user.click(within(dialog).getByRole('button', { name: 'Kullanıcı oluştur' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('Hesap sınırına ulaşıldı.');
  });

  it('creates a sign-in code and says where to use it', async () => {
    const api = fakeServer().on('POST', '/admin/users/:id/signin-codes', {
      status: 201,
      body: { code: 'ABCD-EFGH', expiresAt: Date.now() + 10 * 60_000 },
    });
    const { user } = renderApp('/users');

    await user.click(await screen.findByRole('button', { name: 'Giriş kodu: Zed' }));
    const dialog = screen.getByRole('dialog', { name: 'Giriş kodu' });
    expect(await within(dialog).findByTestId('revealed-code')).toHaveTextContent('ABCD-EFGH');
    expect(within(dialog).getByText(/Kalan süre: (10:00|9:\d\d)/)).toBeInTheDocument();
    expect(within(dialog).getByText(/“Kodla gir” bağlantısını aç/)).toBeInTheDocument();
    // The released TV app has no code form: it shows a code of its own.
    expect(within(dialog).getByText(/TV bu kodu istemez/)).toBeInTheDocument();
    expect(api.to('POST', `/admin/users/${VIEWER.id}/signin-codes`)).toHaveLength(1);
  });

  it('asks before a password reset and shows the new code', async () => {
    const api = fakeServer().on('POST', '/admin/users/:id/invite', {
      status: 201,
      body: { invite: { code: 'WXYZ2345', expiresAt: NOW + 7 * DAY } },
    });
    const { user } = renderApp('/users');
    await user.click(await screen.findByRole('button', { name: 'Parolayı sıfırla: Zed' }));
    const confirm = screen.getByRole('alertdialog', { name: 'Zed için parola sıfırlansın mı?' });
    expect(within(confirm).getByText(/bütün cihazlarından çıkış yapılır/)).toBeInTheDocument();
    expect(api.to('POST', `/admin/users/${VIEWER.id}/invite`)).toHaveLength(0);
    await user.click(within(confirm).getByRole('button', { name: 'Kod oluştur' }));
    expect(await screen.findByTestId('revealed-code')).toHaveTextContent('WXYZ-2345');
  });

  it('asks before disabling and explains that all devices are signed out', async () => {
    const api = fakeServer().on('PATCH', '/admin/users/:id', (req) => ({
      body: { user: { ...VIEWER, ...(req.body as object) } },
    }));
    const { user } = renderApp('/users');

    await user.click(await screen.findByRole('button', { name: 'Devre dışı bırak: Zed' }));
    const dialog = screen.getByRole('alertdialog', { name: 'Zed devre dışı bırakılsın mı?' });
    expect(within(dialog).getByText(/Bütün cihazlarından hemen çıkış yapılır/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Hesabı devre dışı bırak' }));

    expect(await screen.findByText('Zed devre dışı bırakıldı ve her yerden çıkışı yapıldı.')).toBeInTheDocument();
    expect(api.last('PATCH', `/admin/users/${VIEWER.id}`).body).toEqual({ disabled: true });
    expect(screen.getByRole('button', { name: 'Etkinleştir: Zed' })).toBeInTheDocument();
  });

  it('never offers to disable the admin’s own account', async () => {
    fakeServer();
    renderApp('/users');
    await screen.findByRole('button', { name: 'Devre dışı bırak: Zed' });
    expect(screen.queryByRole('button', { name: 'Devre dışı bırak: Ada' })).not.toBeInTheDocument();
  });

  it('signs out all of a user’s devices after confirmation', async () => {
    const api = fakeServer().on('POST', '/admin/users/:id/revoke-devices', { body: { revoked: 1 } });
    const { user } = renderApp('/users');
    await user.click(await screen.findByRole('button', { name: 'Oturumları kapat: Zed' }));
    expect(screen.getByRole('alertdialog', { name: 'Zed hesabının bütün oturumları kapatılsın mı?' })).toBeInTheDocument();
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Oturumları kapat' }));
    expect(await screen.findByText('1 cihazdan çıkış yapıldı.')).toBeInTheDocument();
    expect(api.to('POST', `/admin/users/${VIEWER.id}/revoke-devices`)).toHaveLength(1);
  });
});
