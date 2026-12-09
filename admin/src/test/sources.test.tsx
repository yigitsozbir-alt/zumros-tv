import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { error } from './fakeApi';
import { ADMIN, fakeServer, M3U_SOURCE, NOW, VIEWER, XTREAM_SOURCE } from './fixtures';
import { findHeading, renderApp } from './render';

const created = (name: string) => ({ status: 201, body: { source: { ...M3U_SOURCE, id: 's-new', name } } });

describe('add source', () => {
  it('sends an M3U source exactly as the contract says, shared with every user by default', async () => {
    const api = fakeServer().on('POST', '/admin/sources', created('News'));
    const { user } = renderApp('/sources/new');

    await findHeading('Add source');
    expect(await screen.findByRole('checkbox', { name: /Ada/ })).toBeChecked();
    expect(screen.getByRole('checkbox', { name: /Zed/ })).toBeChecked();
    expect(screen.getByText('New sources are shared with every user by default.')).toBeInTheDocument();
    expect(screen.getByText(/authorized to use/)).toBeInTheDocument();
    expect(screen.getByText(/never shown again/)).toBeInTheDocument();

    await user.type(screen.getByLabelText('Name'), 'News');
    await user.type(screen.getByLabelText('Playlist URL'), 'https://example.com/news.m3u8');
    await user.click(screen.getByRole('button', { name: 'Add source' }));

    await findHeading('Sources');
    const request = api.last('POST', '/admin/sources');
    expect(request.body).toEqual({
      name: 'News',
      kind: 'm3u',
      m3u: { url: 'https://example.com/news.m3u8' },
      enabled: true,
      accessUserIds: [ADMIN.id, VIEWER.id],
    });
    expect(request.headers.get('X-Zumros-Csrf')).toBe('1');
    expect(await screen.findByText('Added News.')).toBeInTheDocument();
  });

  it('sends an Xtream source with only the xtream object and the chosen access', async () => {
    const api = fakeServer().on('POST', '/admin/sources', created('Provider 2'));
    const { user } = renderApp('/sources/new');

    await findHeading('Add source');
    await user.click(screen.getByRole('radio', { name: /Xtream Codes/ }));
    await user.type(screen.getByLabelText('Name'), 'Provider 2');
    await user.type(screen.getByLabelText('Server URL'), 'http://tv.example.com:8080/');
    await user.type(screen.getByLabelText('Username'), 'demo');
    const password = screen.getByLabelText('Password');
    expect(password).toHaveAttribute('type', 'password');
    await user.type(password, 'secret-pass');
    await user.click(screen.getByRole('button', { name: 'Show password' }));
    expect(password).toHaveAttribute('type', 'text');
    await user.click(await screen.findByRole('checkbox', { name: /Zed/ }));
    await user.click(screen.getByRole('button', { name: 'Add source' }));

    await findHeading('Sources');
    expect(api.last('POST', '/admin/sources').body).toEqual({
      name: 'Provider 2',
      kind: 'xtream',
      xtream: { server: 'http://tv.example.com:8080', username: 'demo', password: 'secret-pass' },
      enabled: true,
      accessUserIds: [ADMIN.id],
    });
  });

  it('checks fields like the server before sending', async () => {
    const api = fakeServer();
    const { user } = renderApp('/sources/new');
    await findHeading('Add source');
    await user.type(screen.getByLabelText('Playlist URL'), 'example.com/list.m3u');
    await user.click(screen.getByRole('button', { name: 'Add source' }));

    expect(screen.getByText('Required.')).toBeInTheDocument();
    expect(screen.getByText(/full address starting with http/)).toBeInTheDocument();
    expect(screen.getByLabelText('Name')).toHaveFocus();
    expect(api.to('POST', '/admin/sources')).toHaveLength(0);
  });

  it('puts the server’s validation errors on the fields', async () => {
    fakeServer().on('POST', '/admin/sources', error(400, 'validation_failed', { fields: { 'm3u.url': 'invalid' } }));
    const { user } = renderApp('/sources/new');
    await findHeading('Add source');
    await user.type(screen.getByLabelText('Name'), 'News');
    await user.type(screen.getByLabelText('Playlist URL'), 'https://example.com/x.m3u');
    await user.click(screen.getByRole('button', { name: 'Add source' }));

    expect(await screen.findByText('Not valid.')).toBeInTheDocument();
    expect(screen.getByLabelText('Playlist URL')).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByRole('alert')).toHaveTextContent('Some fields need attention.');
  });
});

describe('edit source', () => {
  it('sends only the credential fields that were typed in, never the others', async () => {
    const api = fakeServer().on('PATCH', '/admin/sources/:id', (req) => ({
      body: { source: { ...XTREAM_SOURCE, ...(req.body as object), version: 2 } },
    }));
    const { user } = renderApp('/sources/s-provider');

    await findHeading('Provider');
    const password = screen.getByLabelText('Password');
    expect(password).toHaveValue('');
    expect(password).toHaveAttribute('placeholder', 'unchanged');
    expect(screen.getByLabelText('Server URL')).toHaveAttribute('placeholder', 'unchanged');
    expect(screen.getByText('tv.example.com:8080')).toBeInTheDocument();

    await user.type(password, 'new-secret');
    await user.click(screen.getByRole('button', { name: 'Save changes' }));
    await screen.findByText('Saved Provider.');
    expect(api.last('PATCH', '/admin/sources/s-provider').body).toEqual({ xtream: { password: 'new-secret' } });
    expect(password).toHaveValue('');

    const name = screen.getByLabelText('Name');
    await user.clear(name);
    await user.type(name, 'Provider HD');
    await user.type(screen.getByLabelText('Server URL'), 'https://tv.example.com/');
    await user.click(screen.getByRole('button', { name: 'Save changes' }));
    await waitFor(() => expect(api.to('PATCH', '/admin/sources/s-provider')).toHaveLength(2));
    expect(api.last('PATCH', '/admin/sources/s-provider').body).toEqual({
      name: 'Provider HD',
      xtream: { server: 'https://tv.example.com' },
    });
    expect(api.to('PUT', '/admin/sources/s-provider/access')).toHaveLength(0);
  });

  it('replaces an M3U address as a whole and changes access with PUT', async () => {
    const api = fakeServer()
      .on('PATCH', '/admin/sources/:id', { body: { source: M3U_SOURCE } })
      .on('PUT', '/admin/sources/:id/access', (req) => ({
        body: { source: { ...M3U_SOURCE, accessUserIds: (req.body as { userIds: string[] }).userIds } },
      }));
    const { user } = renderApp('/sources/s-home');

    await findHeading('Home playlist');
    await user.click(await screen.findByRole('checkbox', { name: /Zed/ }));
    await user.click(screen.getByRole('button', { name: 'Save changes' }));
    await screen.findByText('Saved Home playlist.');
    expect(api.to('PATCH', '/admin/sources/s-home')).toHaveLength(0);
    expect(api.last('PUT', '/admin/sources/s-home/access').body).toEqual({ userIds: [ADMIN.id] });

    await user.type(screen.getByLabelText('Playlist URL'), 'https://example.com/new.m3u8');
    await user.click(screen.getByRole('button', { name: 'Save changes' }));
    await waitFor(() => expect(api.to('PATCH', '/admin/sources/s-home')).toHaveLength(1));
    expect(api.last('PATCH', '/admin/sources/s-home').body).toEqual({ m3u: { url: 'https://example.com/new.m3u8' } });
  });

  it('says so when nothing changed', async () => {
    const api = fakeServer();
    const { user } = renderApp('/sources/s-home');
    await findHeading('Home playlist');
    await screen.findByRole('checkbox', { name: /Zed/ });
    await user.click(screen.getByRole('button', { name: 'Save changes' }));
    expect(await screen.findByText('There are no changes to save.')).toBeInTheDocument();
    expect(api.requests.filter((r) => r.method !== 'GET')).toHaveLength(0);
  });

  it('shows the health that devices reported', async () => {
    fakeServer();
    renderApp('/sources/s-home');
    await findHeading('Home playlist');
    expect(screen.getByText('1,200')).toBeInTheDocument();
    expect(screen.getByText('http_403')).toBeInTheDocument();
    expect(screen.getByText('The server answered HTTP 403.')).toBeInTheDocument();
  });
});

describe('sources list', () => {
  it('asks before deleting, and deletes only after confirmation', async () => {
    const api = fakeServer().on('DELETE', '/admin/sources/:id', { status: 204 });
    const { user } = renderApp('/sources');

    await findHeading('Sources');
    const deleteButton = await screen.findByRole('button', { name: 'Delete: Home playlist' });
    await user.click(deleteButton);
    let dialog = screen.getByRole('alertdialog', { name: 'Delete Home playlist?' });
    expect(within(dialog).getByText(/can’t be undone/)).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Cancel' })).toHaveFocus();

    await user.keyboard('{Escape}');
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
    expect(deleteButton).toHaveFocus();
    await user.click(deleteButton);
    dialog = screen.getByRole('alertdialog');
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(api.to('DELETE', '/admin/sources/s-home')).toHaveLength(0);

    await user.click(deleteButton);
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Delete source' }));

    expect(await screen.findByText('Deleted Home playlist.')).toBeInTheDocument();
    expect(api.to('DELETE', '/admin/sources/s-home')).toHaveLength(1);
    expect(screen.queryByRole('link', { name: 'Home playlist' })).not.toBeInTheDocument();
  });

  it('keeps focus inside the confirmation dialog', async () => {
    fakeServer();
    const { user } = renderApp('/sources');
    await user.click(await screen.findByRole('button', { name: 'Delete: Provider' }));
    const dialog = screen.getByRole('alertdialog');
    const buttons = within(dialog).getAllByRole('button');
    for (let i = 0; i < buttons.length + 1; i++) {
      await user.tab();
      expect(dialog).toContainElement(document.activeElement as HTMLElement);
    }
  });

  it('tests connectivity and explains the outcome and its limits', async () => {
    const api = fakeServer().on('POST', '/admin/sources/:id/test', {
      body: { result: { at: NOW, outcome: 'timeout', latencyMs: 8000 } },
    });
    const { user } = renderApp('/sources');

    await user.click(await screen.findByRole('button', { name: 'Test connectivity: Home playlist' }));
    expect(await screen.findByText('Test failed: Timed out')).toBeInTheDocument();
    expect(screen.getByText('The server did not answer within 8 seconds.')).toBeInTheDocument();
    expect(screen.getByText(/runs from Cloudflare’s network, not from your TV/)).toBeInTheDocument();
    expect(api.to('POST', '/admin/sources/s-home/test')).toHaveLength(1);
  });

  it('shows how long to wait when tests are rate limited', async () => {
    fakeServer().on('POST', '/admin/sources/:id/test', error(429, 'rate_limited', {}, { 'Retry-After': '120' }));
    const { user } = renderApp('/sources');
    await user.click(await screen.findByRole('button', { name: 'Test connectivity: Provider' }));
    expect(await screen.findByText('Too many attempts. Try again in 2 minutes.')).toBeInTheDocument();
  });

  it('reorders with PATCH position, numbering from zero', async () => {
    const api = fakeServer().on('PATCH', '/admin/sources/:id', (req, { id }) => ({
      body: { source: { ...(id === 's-home' ? M3U_SOURCE : XTREAM_SOURCE), ...(req.body as object) } },
    }));
    const { user } = renderApp('/sources');

    expect(await screen.findByRole('button', { name: 'Move Home playlist up' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Move Provider up' }));

    await screen.findByText('Moved Provider.');
    expect(api.last('PATCH', '/admin/sources/s-provider').body).toEqual({ position: 0 });
    expect(api.last('PATCH', '/admin/sources/s-home').body).toEqual({ position: 1 });
    const names = screen.getAllByRole('heading', { level: 2 }).map((h) => h.textContent);
    expect(names).toEqual(['Provider', 'Home playlist']);
    expect(screen.getByRole('button', { name: 'Move Provider down' })).toHaveFocus();
  });

  it('enables, disables and asks devices to reload', async () => {
    const api = fakeServer()
      .on('PATCH', '/admin/sources/:id', (req) => ({ body: { source: { ...M3U_SOURCE, ...(req.body as object) } } }))
      .on('POST', '/admin/sources/:id/refresh', { body: { source: { ...M3U_SOURCE, version: 4 } } });
    const { user } = renderApp('/sources');

    const toggle = await screen.findByRole('switch', { name: 'Home playlist enabled' });
    expect(toggle).toHaveAttribute('aria-checked', 'true');
    await user.click(toggle);
    expect(await screen.findByText(/Home playlist is disabled/)).toBeInTheDocument();
    expect(api.last('PATCH', '/admin/sources/s-home').body).toEqual({ enabled: false });
    expect(screen.getByRole('switch', { name: 'Home playlist enabled' })).toHaveAttribute('aria-checked', 'false');

    await user.click(screen.getByRole('button', { name: 'Reload on devices: Home playlist' }));
    expect(await screen.findByText(/download Home playlist again/)).toBeInTheDocument();
    expect(api.to('POST', '/admin/sources/s-home/refresh')).toHaveLength(1);
    expect(screen.getByText('Version 4')).toBeInTheDocument();
  });

  it('shows an empty state with a way to add the first source', async () => {
    fakeServer().on('GET', '/admin/sources', { body: { sources: [] } });
    renderApp('/sources');
    expect(await screen.findByText('No sources yet')).toBeInTheDocument();
    expect(screen.getAllByRole('link', { name: 'Add source' }).length).toBeGreaterThan(0);
  });
});
