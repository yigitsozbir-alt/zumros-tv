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

    await findHeading('Devices');
    expect(api.last('GET', '/admin/devices').query.get('includeRevoked')).toBe('true');
    const row = (await screen.findByText('Firefox on Linux')).closest('tr') as HTMLElement;
    expect(within(row).getByText('This browser')).toBeInTheDocument();
    expect(screen.queryByText('Old phone')).not.toBeInTheDocument();

    await user.click(screen.getByRole('radio', { name: /Revoked/ }));
    expect(screen.getByText('Old phone')).toBeInTheDocument();
    await user.click(screen.getByRole('radio', { name: /Active/ }));

    await user.click(screen.getByRole('button', { name: 'Revoke: Living room TV' }));
    const dialog = screen.getByRole('alertdialog', { name: 'Revoke Living room TV?' });
    await user.click(within(dialog).getByRole('button', { name: 'Revoke device' }));

    expect(await screen.findByText('Living room TV is signed out.')).toBeInTheDocument();
    expect(api.to('POST', '/admin/devices/d-tv/revoke')).toHaveLength(1);
    expect(screen.queryByRole('button', { name: 'Revoke: Living room TV' })).not.toBeInTheDocument();
  });

  it('signs the panel out when its own session is revoked', async () => {
    fakeServer().on('POST', '/admin/devices/:id/revoke', { status: 204 });
    const { user } = renderApp('/devices');
    await user.click(await screen.findByRole('button', { name: 'Revoke: Firefox on Linux' }));
    const dialog = screen.getByRole('alertdialog');
    expect(within(dialog).getByText(/browser you are using now/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Revoke device' }));
    await findHeading('Sign in to the admin panel');
  });
});

describe('pairing a TV', () => {
  it('sends the typed code with the chosen account and says the TV opens by itself', async () => {
    const api = fakeServer().on('POST', '/admin/pairings', {
      body: { device: { name: 'Bedroom TV', platform: 'android-tv' }, user: { id: VIEWER.id, username: VIEWER.username, displayName: VIEWER.displayName } },
    });
    const { user } = renderApp('/devices');

    await findHeading('Devices');
    const card = (await screen.findByRole('heading', { name: 'Pair a TV' })).closest('section') as HTMLElement;
    expect(within(card).getByRole('combobox', { name: 'Account' })).toHaveValue(VIEWER.id);
    await user.type(within(card).getByRole('textbox', { name: /Code shown on the TV/ }), 'abcd efgh');
    await user.click(within(card).getByRole('button', { name: 'Pair TV' }));

    expect(await within(card).findByText(`Bedroom TV is paired with ${VIEWER.displayName}. It opens within a few seconds.`)).toBeInTheDocument();
    expect(api.last('POST', '/admin/pairings').body).toEqual({ code: 'ABCD-EFGH', userId: VIEWER.id });
    expect(within(card).getByRole('textbox', { name: /Code shown on the TV/ })).toHaveValue('');
  });

  it('explains a code no TV is waiting with, and refuses an incomplete one without asking', async () => {
    const api = fakeServer().on('POST', '/admin/pairings', error(404, 'pairing_not_found'));
    const { user } = renderApp('/devices');
    const card = (await screen.findByRole('heading', { name: 'Pair a TV' })).closest('section') as HTMLElement;
    const field = within(card).getByRole('textbox', { name: /Code shown on the TV/ });

    await user.type(field, 'ABC');
    await user.click(within(card).getByRole('button', { name: 'Pair TV' }));
    expect(await within(card).findByText('Type the eight characters the TV shows.')).toBeInTheDocument();
    expect(api.to('POST', '/admin/pairings')).toHaveLength(0);

    await user.clear(field);
    await user.type(field, 'ABCD-EFGH');
    await user.click(within(card).getByRole('button', { name: 'Pair TV' }));
    expect(await within(card).findByText(/No TV is waiting with this code/)).toBeInTheDocument();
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

    await findHeading('Diagnostics');
    expect(await screen.findByText('First report')).toBeInTheDocument();
    expect(screen.getAllByText(/The server took too long to answer/).length).toBeGreaterThan(0);
    expect(screen.getByText(/The server answered HTTP 404/)).toBeInTheDocument();
    expect(screen.getAllByText('Home playlist').length).toBeGreaterThan(0);

    await user.click(screen.getByRole('button', { name: 'Load more' }));
    expect(await screen.findByText('Third report')).toBeInTheDocument();
    expect(screen.getByText('First report')).toBeInTheDocument();
    const more = api.last('GET', '/admin/diagnostics').query;
    expect(more.get('before')).toBe('cursor-1');
    expect(more.get('limit')).toBe('50');
    expect(screen.queryByRole('button', { name: 'Load more' })).not.toBeInTheDocument();
    expect(screen.getByText('That is everything.')).toHaveFocus();

    await user.selectOptions(screen.getByLabelText('Report type'), 'playlist_error');
    await screen.findByText('Second report');
    const filtered = api.last('GET', '/admin/diagnostics').query;
    expect(filtered.get('kind')).toBe('playlist_error');
    expect(filtered.get('before')).toBeNull();
  });

  it('shows an empty state', async () => {
    fakeServer().on('GET', '/admin/diagnostics', { body: { events: [], nextBefore: null } });
    renderApp('/diagnostics');
    expect(await screen.findByText('No reports')).toBeInTheDocument();
  });
});

describe('audit history', () => {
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

    await findHeading('Audit history');
    expect(await screen.findByText('Added a source')).toBeInTheDocument();
    expect(screen.getByText('Revoked a device')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Load more' }));
    expect(await screen.findByText('Failed sign-in')).toBeInTheDocument();
    expect(screen.getByText('Not signed in')).toBeInTheDocument();
    expect(api.last('GET', '/admin/audit').query.get('before')).toBe('a-cursor');
  });
});

describe('settings', () => {
  it('changes the password: current key from prelogin, new key with a fresh salt', async () => {
    const api = fakeServer().on('POST', '/me/password', { status: 204 });
    const { user } = renderApp('/settings');

    await findHeading('Settings');
    await user.type(screen.getByLabelText('Current password'), 'old password 1');
    await user.type(screen.getByLabelText('New password'), 'new password 22');
    await user.type(screen.getByLabelText('Confirm new password'), 'new password 22');
    await user.click(screen.getByRole('button', { name: 'Change password' }));

    expect(await screen.findByText('Your password is changed.')).toBeInTheDocument();
    expect(api.last('POST', '/auth/prelogin').body).toEqual({ username: SESSION.user.username });
    const body = api.last('POST', '/me/password').body as {
      currentAuthKey: string;
      password: { salt: string; iterations: number; authKey: string };
    };
    expect(body.currentAuthKey).toBe(nodeAuthKey('old password 1', KDF.salt, KDF.iterations));
    expect(body.password.iterations).toBe(600_000);
    expect(Buffer.from(body.password.salt, 'base64')).toHaveLength(16);
    expect(body.password.authKey).toBe(nodeAuthKey('new password 22', body.password.salt, 600_000));
    expect(screen.getByLabelText('Current password')).toHaveValue('');
  });

  it('marks a wrong current password and stays signed in', async () => {
    fakeServer().on('POST', '/me/password', error(401, 'invalid_credentials'));
    const { user } = renderApp('/settings');
    await findHeading('Settings');
    await user.type(screen.getByLabelText('Current password'), 'not my password');
    await user.type(screen.getByLabelText('New password'), 'new password 22');
    await user.type(screen.getByLabelText('Confirm new password'), 'new password 22');
    await user.click(screen.getByRole('button', { name: 'Change password' }));
    expect(await screen.findByText('The current password is wrong.')).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Settings');
  });

  it('creates a sign-in code for the admin’s own account and shows versions', async () => {
    const api = fakeServer().on('POST', '/me/signin-codes', {
      status: 201,
      body: { code: 'MN34PQ56', expiresAt: Date.now() + 10 * 60_000 },
    });
    const { user } = renderApp('/settings');
    await findHeading('Settings');
    expect(await screen.findByText('v1')).toBeInTheDocument();
    expect(screen.getByText('In sync with the server')).toBeInTheDocument();
    expect(screen.getByText('0.1.0')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Create sign-in code' }));
    expect(await screen.findByTestId('revealed-code')).toHaveTextContent('MN34-PQ56');
    expect(api.to('POST', '/me/signin-codes')).toHaveLength(1);
  });
});

describe('dashboard', () => {
  it('shows counts, recent errors and recent activity, and creates a sign-in code for a chosen user', async () => {
    const api = fakeServer().on('POST', '/admin/users/:id/signin-codes', {
      status: 201,
      body: { code: 'QRST2345', expiresAt: Date.now() + 10 * 60_000 },
    });
    const { user } = renderApp('/');

    await findHeading('Dashboard');
    expect(await screen.findByText('None disabled')).toBeInTheDocument();
    expect(screen.getByText('1 revoked')).toBeInTheDocument();
    expect(screen.getByText('network_timeout')).toBeInTheDocument();
    expect(screen.getByText('Added a source')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Add source' })).toHaveAttribute('href', '/sources/new');

    await user.click(screen.getByRole('button', { name: 'Create sign-in code' }));
    const dialog = await screen.findByRole('dialog', { name: 'Sign-in code' });
    expect(within(dialog).getByLabelText('User')).toHaveValue('u-viewer');
    await user.click(within(dialog).getByRole('button', { name: 'Create sign-in code' }));
    expect(await within(screen.getByRole('dialog')).findByTestId('revealed-code')).toHaveTextContent('QRST-2345');
    expect(api.to('POST', '/admin/users/u-viewer/signin-codes')).toHaveLength(1);
  });

  it('offers a retry when it cannot load', async () => {
    const api = fakeServer().on('GET', '/admin/dashboard', error(500, 'internal'));
    const { user } = renderApp('/');
    expect(await screen.findByText('Couldn’t load this page.')).toBeInTheDocument();
    api.on('GET', '/admin/dashboard', { body: (await import('./fixtures')).DASHBOARD });
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('1 revoked')).toBeInTheDocument();
  });
});

describe('navigation', () => {
  it('opens the menu, traps focus in it, and closes it on Escape', async () => {
    fakeServer();
    const { user } = renderApp('/');
    await findHeading('Dashboard');
    const menuButton = screen.getByRole('button', { name: 'Open menu' });
    await user.click(menuButton);
    const drawer = screen.getByRole('dialog', { name: 'Menu' });
    expect(within(drawer).getByRole('link', { name: 'Devices' })).toBeInTheDocument();
    expect(drawer).toContainElement(document.activeElement as HTMLElement);
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('dialog', { name: 'Menu' })).not.toBeInTheDocument();
    expect(menuButton).toHaveFocus();

    await user.click(menuButton);
    await user.click(within(screen.getByRole('dialog', { name: 'Menu' })).getByRole('link', { name: 'Devices' }));
    await findHeading('Devices');
    expect(screen.queryByRole('dialog', { name: 'Menu' })).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 1 })).toHaveFocus();
  });

  it('shows a not-found page for unknown addresses', async () => {
    fakeServer();
    renderApp('/nowhere');
    await findHeading('Page not found');
  });
});
