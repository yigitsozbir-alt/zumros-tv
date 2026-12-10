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

    await findHeading('Users');
    await user.click(screen.getByRole('button', { name: 'Create user' }));
    let dialog = screen.getByRole('dialog', { name: 'Create user' });
    expect(within(dialog).getByLabelText('Role')).toHaveValue('user');
    await user.type(within(dialog).getByLabelText('Username'), 'Kim');
    await user.type(within(dialog).getByLabelText('Display name'), 'Kim');
    await user.click(within(dialog).getByRole('button', { name: 'Create user' }));

    dialog = await screen.findByRole('dialog', { name: 'Invite code' });
    expect(api.last('POST', '/admin/users').body).toEqual({ username: 'kim', displayName: 'Kim', role: 'user' });
    expect(within(dialog).getByTestId('revealed-code')).toHaveTextContent('7KQ4-MZ2P');
    expect(within(dialog).getByLabelText('Invite link')).toHaveValue(`${window.location.origin}/invite?code=7KQ4-MZ2P`);
    expect(within(dialog).getByText(/shown only once/)).toBeInTheDocument();
    expect(within(dialog).getByText(/Expires/)).toBeInTheDocument();
    expect(api.to('GET', '/admin/users').length).toBe(2);

    await user.click(within(dialog).getByRole('button', { name: 'Done' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.queryByText('7KQ4-MZ2P')).not.toBeInTheDocument();
    expect(document.body.innerHTML).not.toContain('7KQ4');
  });

  it('explains the account limit', async () => {
    fakeServer().on('POST', '/admin/users', error(409, 'user_limit_reached'));
    const { user } = renderApp('/users');
    await findHeading('Users');
    await user.click(screen.getByRole('button', { name: 'Create user' }));
    const dialog = screen.getByRole('dialog', { name: 'Create user' });
    await user.type(within(dialog).getByLabelText('Username'), 'kim');
    await user.type(within(dialog).getByLabelText('Display name'), 'Kim');
    await user.click(within(dialog).getByRole('button', { name: 'Create user' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('The account limit is reached.');
  });

  it('creates a sign-in code and says how to use it on the TV', async () => {
    const api = fakeServer().on('POST', '/admin/users/:id/signin-codes', {
      status: 201,
      body: { code: 'ABCD-EFGH', expiresAt: Date.now() + 10 * 60_000 },
    });
    const { user } = renderApp('/users');

    await user.click(await screen.findByRole('button', { name: 'Sign-in code: Zed' }));
    const dialog = screen.getByRole('dialog', { name: 'Sign-in code' });
    expect(await within(dialog).findByTestId('revealed-code')).toHaveTextContent('ABCD-EFGH');
    expect(within(dialog).getByText(/Expires in (10:00|9:\d\d)/)).toBeInTheDocument();
    expect(within(dialog).getByText(/Code from another device/)).toBeInTheDocument();
    expect(api.to('POST', `/admin/users/${VIEWER.id}/signin-codes`)).toHaveLength(1);
  });

  it('asks before a password reset and shows the new code', async () => {
    const api = fakeServer().on('POST', '/admin/users/:id/invite', {
      status: 201,
      body: { invite: { code: 'WXYZ2345', expiresAt: NOW + 7 * DAY } },
    });
    const { user } = renderApp('/users');
    await user.click(await screen.findByRole('button', { name: 'Reset password: Zed' }));
    const confirm = screen.getByRole('alertdialog', { name: 'Reset Zed’s password?' });
    expect(within(confirm).getByText(/all their devices are signed out/)).toBeInTheDocument();
    expect(api.to('POST', `/admin/users/${VIEWER.id}/invite`)).toHaveLength(0);
    await user.click(within(confirm).getByRole('button', { name: 'Create code' }));
    expect(await screen.findByTestId('revealed-code')).toHaveTextContent('WXYZ-2345');
  });

  it('asks before disabling and explains that all devices are signed out', async () => {
    const api = fakeServer().on('PATCH', '/admin/users/:id', (req) => ({
      body: { user: { ...VIEWER, ...(req.body as object) } },
    }));
    const { user } = renderApp('/users');

    await user.click(await screen.findByRole('button', { name: 'Disable: Zed' }));
    const dialog = screen.getByRole('alertdialog', { name: 'Disable Zed?' });
    expect(within(dialog).getByText(/signed out on all their devices/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Disable account' }));

    expect(await screen.findByText('Zed is disabled and signed out everywhere.')).toBeInTheDocument();
    expect(api.last('PATCH', `/admin/users/${VIEWER.id}`).body).toEqual({ disabled: true });
    expect(screen.getByRole('button', { name: 'Enable: Zed' })).toBeInTheDocument();
  });

  it('never offers to disable the admin’s own account', async () => {
    fakeServer();
    renderApp('/users');
    await screen.findByRole('button', { name: 'Disable: Zed' });
    expect(screen.queryByRole('button', { name: 'Disable: Ada' })).not.toBeInTheDocument();
  });

  it('signs out all of a user’s devices after confirmation', async () => {
    const api = fakeServer().on('POST', '/admin/users/:id/revoke-devices', { body: { revoked: 1 } });
    const { user } = renderApp('/users');
    await user.click(await screen.findByRole('button', { name: 'Sign out devices: Zed' }));
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Sign out devices' }));
    expect(await screen.findByText('Signed out 1 device.')).toBeInTheDocument();
    expect(api.to('POST', `/admin/users/${VIEWER.id}/revoke-devices`)).toHaveLength(1);
  });
});
