import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { navigate } from '../lib/router';
import type { Room } from '../lib/types';
import { error } from './fakeApi';
import { installFakeSocket, lastSocket } from './fakeSocket';
import { ADMIN, fakeServer, NOW, SESSION, VIEWER } from './fixtures';
import { findHeading, renderApp } from './render';

const HOUR = 60 * 60_000;
const ZED = { userId: VIEWER.id, name: 'Zed' };
const LIN = { userId: 'u-lin', name: 'Lin' };

const room = (over: Partial<Room> = {}): Room => ({
  id: 'r1',
  name: 'Maç akşamı',
  ownerId: ADMIN.id,
  controlMode: 'owner',
  expiresAt: NOW + 12 * HOUR,
  channel: null,
  rev: 0,
  channelBy: null,
  members: [{ userId: ADMIN.id, name: 'Ada', role: 'owner', online: true }],
  invited: [],
  ...over,
});
const friends = (over = {}) => ({ body: { friends: [], incoming: [], outgoing: [], codeExpiresAt: null, ...over } });

describe('who sees what', () => {
  it('takes an ordinary account to Watch Party, whichever panel page it asks for', async () => {
    const api = fakeServer({ role: 'user' });
    for (const path of ['/', '/users', '/devices']) {
      const { unmount } = renderApp(path);
      await findHeading('Watch Party');
      expect(window.location.pathname).toBe('/watch');
      expect(document.documentElement.dataset.theme).toBe('watch');
      unmount();
    }
    expect(api.requests.filter((r) => r.path.startsWith('/admin'))).toEqual([]);
    expect(document.documentElement.dataset.theme).toBeUndefined();
  });

  it('keeps its own sources reachable at the panel’s address', async () => {
    fakeServer({ role: 'user' });
    renderApp('/sources/s-home');
    await findHeading('Home playlist');
    expect(window.location.pathname).toBe('/watch/sources/s-home');
  });

  it('offers the administrator both', async () => {
    fakeServer();
    const { user } = renderApp('/');
    await findHeading('Genel bakış');
    await user.click(within(screen.getByRole('navigation', { name: 'Ana menü' })).getByRole('link', { name: 'Watch Party' }));
    await findHeading('Watch Party');
    await user.click(screen.getByRole('link', { name: 'Hesabım' }));
    await user.click(await screen.findByRole('link', { name: /Yönetim paneli/ }));
    await findHeading('Genel bakış');
  });

  it('signs in with Watch Party’s look from its own address, and signs out to it', async () => {
    const api = fakeServer({ signedIn: false }).on('POST', '/auth/login', {
      body: { session: { ...SESSION, user: VIEWER } },
    });
    const { user } = renderApp('/watch/friends');
    await findHeading('Giriş yap');
    expect(document.documentElement.dataset.theme).toBe('watch');
    await user.type(screen.getByLabelText('Kullanıcı adı'), 'zed');
    await user.type(screen.getByLabelText('Parola'), 'some password');
    await user.click(screen.getByRole('button', { name: 'Giriş yap' }));
    await findHeading('Arkadaşlar');

    await user.click(screen.getByRole('link', { name: 'Hesabım' }));
    await user.click(await screen.findByRole('button', { name: 'Çıkış yap' }));
    await findHeading('Giriş yap');
    expect(screen.getByText('Çıkış yaptın.')).toBeInTheDocument();
    expect(api.to('POST', '/auth/logout')).toHaveLength(1);
  });
});

describe('friends', () => {
  it('makes a code, and sends the code of a friend', async () => {
    const api = fakeServer()
      .on('POST', '/friends/code', { status: 201, body: { code: 'KM37QZ8X', expiresAt: NOW + 24 * HOUR } })
      .on('POST', '/friends/requests', { status: 201, body: { status: 'pending', friend: ZED } });
    const { user } = renderApp('/watch/friends?ekle=1');
    const dialog = await screen.findByRole('dialog', { name: 'Arkadaş ekle' });
    expect(window.location.search).toBe('');
    await user.click(within(dialog).getByRole('button', { name: 'Kod üret' }));
    expect(await within(dialog).findByTestId('revealed-code')).toHaveTextContent('KM37-QZ8X');

    await user.click(within(dialog).getByRole('radio', { name: 'Kod gir' }));
    await user.click(within(dialog).getByRole('button', { name: 'İstek gönder' }));
    expect(within(dialog).getByText(/Kodlar 8 karakterdir/)).toBeInTheDocument();
    await user.type(within(dialog).getByLabelText('Arkadaşının kodu'), 'km37-qz8y');
    await user.click(within(dialog).getByRole('button', { name: 'İstek gönder' }));
    expect(await screen.findByText(/^İstek gitti: Zed\./)).toBeInTheDocument();
    expect(api.last('POST', '/friends/requests').body).toEqual({ code: 'KM37QZ8Y' });
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('answers a request, and unfriends only after asking', async () => {
    const api = fakeServer()
      .on('GET', '/friends', friends({ incoming: [{ ...ZED, at: NOW }] }))
      .on('POST', '/friends/:id/accept', { status: 204 })
      .on('DELETE', '/friends/:id', { status: 204 });
    const { user } = renderApp('/watch/friends');
    expect(await screen.findByText('14 gün içinde yanıtla')).toBeInTheDocument();
    api.on('GET', '/friends', friends({ friends: [{ ...ZED, since: NOW }] }));
    await user.click(screen.getByRole('button', { name: 'Kabul et' }));
    expect(await screen.findByText('Zed ile artık arkadaşsınız.')).toBeInTheDocument();

    await user.click(await screen.findByRole('button', { name: /^Zed/ }));
    await user.click(within(screen.getByRole('dialog', { name: 'Zed' })).getByRole('button', { name: 'Arkadaşlıktan çıkar' }));
    expect(api.to('DELETE', '/friends/:id')).toHaveLength(0);
    api.on('GET', '/friends', friends());
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Arkadaşlıktan çıkar' }));
    expect(await screen.findByText(/Henüz arkadaşın yok/)).toBeInTheDocument();
    expect(api.to('DELETE', `/friends/${ZED.userId}`)).toHaveLength(1);
  });
});

/** A server that has answered once about the rooms and takes its time for the next answer. */
function slowFromNowOn(api: ReturnType<typeof fakeServer>) {
  api.on('GET', '/rooms', () => new Promise(() => undefined));
}

/** The page's WebSocket, once the ticket for it has come. */
async function roomSocket() {
  await waitFor(() => expect(lastSocket()).toBeDefined());
  return lastSocket();
}

describe('rooms', () => {
  it('sets a room up with a name, who changes the channel, and invitations', async () => {
    installFakeSocket();
    const api = fakeServer()
      .on('GET', '/friends', friends({ friends: [{ ...ZED, since: NOW }, { ...LIN, since: NOW }] }))
      .on('POST', '/rooms', { status: 201, body: { room: room() } })
      .on('POST', '/rooms/:id/invites', { status: 201, body: { room: room({ invited: [ZED] }) } });
    const { user } = renderApp(`/watch/new?kim=${ZED.userId}`);
    await findHeading('Özel oda kur');
    expect(await screen.findByRole('checkbox', { name: 'Zed' })).toBeChecked();
    expect(screen.getByRole('checkbox', { name: 'Lin' })).not.toBeChecked();
    await user.click(screen.getByRole('radio', { name: 'Kendin yaz' }));
    await user.click(screen.getByRole('button', { name: 'Odayı kur' }));
    expect(screen.getByText('Bu alan zorunlu.')).toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: 'Kendin yaz' }), 'Derbi');
    await user.click(screen.getByRole('radio', { name: /Odadaki herkes/ }));
    await user.click(screen.getByRole('button', { name: 'Odayı kur' }));
    await waitFor(() => expect(window.location.pathname).toBe('/watch/room/r1'));
    expect(api.last('POST', '/rooms').body).toEqual({ name: 'Derbi', controlMode: 'members' });
    expect(api.to('POST', '/rooms/r1/invites').map((r) => r.body)).toEqual([{ userId: ZED.userId }]);
  });

  it('shows an invitation before joining, and what has become of it', async () => {
    installFakeSocket();
    const api = fakeServer()
      .on('GET', '/rooms', { body: { room: null, invites: [{ roomId: 'r9', from: ZED, at: NOW }] } })
      .on('POST', '/rooms/:id/join', error(409, 'room_closed'));
    const { user } = renderApp('/watch');
    await user.click(await screen.findByRole('button', { name: /Zed/ }));
    const dialog = screen.getByRole('dialog', { name: 'Zed seni odasına davet etti' });
    expect(within(dialog).getByText(/odadaki herkes adını görür/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Odaya katıl' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent(/artık geçerli değil/);

    api.on('POST', '/rooms/:id/join', { body: { room: room({ id: 'r9' }) } });
    await user.click(within(dialog).getByRole('button', { name: 'Odaya katıl' }));
    await waitFor(() => expect(window.location.pathname).toBe('/watch/room/r9'));
  });

  it('says that a list is not up to date, and leaves it on the page', async () => {
    const api = fakeServer()
      .on('GET', '/rooms', { body: { room: null, invites: [{ roomId: 'r9', from: LIN, at: NOW }] } })
      .on('GET', '/friends', friends({ friends: [{ ...ZED, since: NOW }] }));
    const { user } = renderApp('/watch');
    expect(await screen.findByText('Lin')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    api.on('GET', '/rooms', error(503, 'unavailable')).on('GET', '/friends', error(503, 'unavailable'));
    await user.click(screen.getByRole('button', { name: 'Yenile' }));
    const alert = await screen.findByRole('alert');
    expect(screen.getByText('Lin')).toBeInTheDocument();
    slowFromNowOn(api);
    await user.click(within(alert).getByRole('button', { name: 'Tekrar dene' }));
    expect(screen.getByRole('alert')).toBeInTheDocument();

    await user.click(screen.getByRole('link', { name: /Arkadaşlar$/ }));
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(screen.getByText('Zed')).toBeInTheDocument();
    api.on('GET', '/rooms', { body: { room: null, invites: [] } }).on('GET', '/friends', friends({ friends: [{ ...ZED, since: NOW }] }));
    await user.click(within(screen.getByRole('alert')).getByRole('button', { name: 'Tekrar dene' }));
    await waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument());
    expect(screen.getByText('Zed')).toBeInTheDocument();
  });

  it('takes an invitation back that is gone already without a complaint, and looks again after a failure', async () => {
    installFakeSocket();
    const api = fakeServer()
      .on('GET', '/rooms/:id', { body: { room: room({ invited: [LIN, ZED] }) } })
      .on('DELETE', '/rooms/:id/invites/:userId', error(404, 'not_found'));
    const { user } = renderApp('/watch/room/r1');
    const server = await roomSocket();
    act(() => server.say({ type: 'hello', you: ADMIN.id, serverTime: Date.now(), room: room(), messages: [] }));
    await findHeading('Maç akşamı');
    await user.click(screen.getAllByRole('button', { name: 'Katılımcılar' })[0] as HTMLElement);
    const people = await screen.findByRole('dialog', { name: 'Katılımcılar' });
    await within(people).findByText('Lin');
    // Lin has said no in the meantime.
    api.on('GET', '/rooms/:id', { body: { room: room({ invited: [ZED] }) } });
    await user.click(within(people).getByRole('button', { name: 'Geri al: Lin' }));
    await waitFor(() => expect(within(people).queryByText('Lin')).not.toBeInTheDocument());
    const notices = screen.getByRole('region', { name: 'Bildirimler' });
    expect(notices).toHaveTextContent(/^$/);

    const looks = api.to('GET', '/rooms/:id').length;
    api.on('DELETE', '/rooms/:id/invites/:userId', error(503, 'unavailable'));
    await user.click(within(people).getByRole('button', { name: 'Geri al: Zed' }));
    await waitFor(() => expect(notices).not.toHaveTextContent(/^$/));
    await waitFor(() => expect(api.to('GET', '/rooms/:id').length).toBeGreaterThan(looks));
  });

  it('talks, reacts, names the channel and shows how the room ends', async () => {
    installFakeSocket();
    const both = room({
      channel: { name: 'Örnek Spor' },
      channelBy: ZED.userId,
      rev: 1,
      members: [
        { userId: ADMIN.id, name: 'Ada', role: 'owner', online: true },
        { userId: ZED.userId, name: 'Zed', role: 'member', online: true },
      ],
    });
    fakeServer().on('GET', '/rooms/:id', { body: { room: { ...both, invited: [LIN] } } });
    const { user } = renderApp('/watch/room/r1');
    expect(await screen.findByText('Bağlanıyor…')).toBeInTheDocument();
    const server = await roomSocket();
    act(() => server.say({ type: 'hello', you: ADMIN.id, serverTime: Date.now(), room: both, messages: [] }));

    await findHeading('Maç akşamı');
    expect(screen.getByText('2 kişi · Sohbet açık')).toBeInTheDocument();
    expect(screen.getByText('Örnek Spor')).toBeInTheDocument();
    expect(screen.getByText('Zed seçti')).toBeInTheDocument();

    const field = screen.getByRole('textbox', { name: 'Mesaj yaz' });
    expect(screen.getByRole('button', { name: 'Gönder' })).toBeDisabled();
    await user.type(field, 'Merhaba{Enter}');
    expect(JSON.parse(server.sent[0] as string)).toMatchObject({ type: 'chat', text: 'Merhaba' });
    expect(field).toHaveValue('');
    await user.click(screen.getByRole('button', { name: '⚽ tepkisi gönder' }));
    expect(JSON.parse(server.sent[1] as string)).toEqual({ type: 'reaction', emoji: '⚽' });
    act(() => {
      server.say({ type: 'chat', id: 'm1', userId: ZED.userId, text: 'Selam!', at: Date.now(), clientMsgId: 'z1' });
      server.say({ type: 'reaction', userId: ZED.userId, emoji: '👏', at: Date.now() });
      server.say({ type: 'reaction', userId: ZED.userId, emoji: '👏', at: Date.now() });
    });
    expect(within(screen.getByRole('log')).getByText('Selam!')).toBeInTheDocument();
    expect(screen.getByText(/×2/)).toHaveTextContent('👏Zed ×2');

    // Who is seated and who is still asked.
    await user.click(screen.getAllByRole('button', { name: 'Katılımcılar' })[0] as HTMLElement);
    const people = await screen.findByRole('dialog', { name: 'Katılımcılar' });
    expect(within(people).getByText('Lin')).toBeInTheDocument();
    expect(within(people).getByRole('button', { name: /^Çıkar: Zed/ })).toBeInTheDocument();
    await user.click(within(people).getByRole('button', { name: 'Kapat' }));

    act(() => server.end(4409));
    await findHeading('Oda kapatıldı');
    expect(screen.getByRole('link', { name: 'Odalarıma dön' })).toHaveAttribute('href', '/watch');
  });

  it('counts what came while an earlier part of the talk is read, however long the talk is', async () => {
    installFakeSocket();
    const long = room({ rev: 1, channel: { name: 'Örnek Spor' } });
    fakeServer().on('GET', '/rooms/:id', { body: { room: long } });
    const { user } = renderApp('/watch/room/r1');
    const server = await roomSocket();
    const start = Date.now() - HOUR;
    const message = (n: number) => ({ id: `m${n}`, userId: ZED.userId, text: `Mesaj ${n}`, at: start + n, clientMsgId: `z${n}` });
    const says = (from: number, to: number) =>
      act(() => {
        for (let n = from; n <= to; n++) server.say({ type: 'chat', ...message(n) });
      });
    act(() =>
      server.say({
        type: 'hello',
        you: ADMIN.id,
        serverTime: Date.now(),
        room: long,
        messages: Array.from({ length: 100 }, (_, i) => message(i + 1)),
      }),
    );
    const log = await screen.findByRole('log');
    Object.defineProperties(log, { scrollHeight: { value: 5_000 }, clientHeight: { value: 400 } });
    log.scrollTop = 1_000;
    fireEvent.scroll(log);

    says(101, 101);
    expect(screen.getByRole('button', { name: '1 yeni mesaj' })).toBeInTheDocument();
    says(102, 499);
    for (let n = 500; n <= 502; n++) says(n, n);
    expect(screen.getByRole('button', { name: '402 yeni mesaj' })).toBeInTheDocument();
    expect(within(log).getByText('Mesaj 502')).toBeInTheDocument();
    expect(within(log).queryByText('Mesaj 1')).toBeNull();

    await user.click(screen.getByRole('button', { name: '402 yeni mesaj' }));
    expect(log.scrollTop).toBe(5_000);
    says(503, 503);
    expect(screen.queryByRole('button', { name: /yeni mesaj/ })).toBeNull();
  });

  it('takes a room its owner closes off the list at once', async () => {
    installFakeSocket();
    const api = fakeServer()
      .on('GET', '/rooms', { body: { room: room(), invites: [] } })
      .on('GET', '/rooms/:id', { body: { room: room() } })
      .on('POST', '/rooms/:id/close', { status: 204 });
    const { user } = renderApp('/watch/room/r1');
    const server = await roomSocket();
    act(() => server.say({ type: 'hello', you: ADMIN.id, serverTime: Date.now(), room: room(), messages: [] }));
    await findHeading('Maç akşamı');
    slowFromNowOn(api);
    const looks = api.to('GET', '/rooms').length;
    await user.click(screen.getByRole('button', { name: 'Oda ayarları' }));
    await user.click(await screen.findByRole('button', { name: /^Odayı kapat/ }));
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Odayı kapat' }));
    expect(await screen.findByRole('link', { name: 'Özel oda kur' })).toBeInTheDocument();
    expect(window.location.pathname).toBe('/watch');
    expect(screen.queryByText('Maç akşamı')).not.toBeInTheDocument();
    expect(api.to('POST', '/rooms/r1/close')).toHaveLength(1);
    expect(api.to('GET', '/rooms').length).toBeGreaterThan(looks);
  });

  it('shows the list as the room left it: a new one is there, an ended one is not', async () => {
    installFakeSocket();
    const api = fakeServer().on('GET', '/rooms/:id', { body: { room: room() } });
    const { user } = renderApp('/watch');
    await screen.findByRole('link', { name: 'Özel oda kur' });
    slowFromNowOn(api);
    act(() => navigate('/watch/room/r1'));
    const server = await roomSocket();
    act(() => server.say({ type: 'hello', you: ADMIN.id, serverTime: Date.now(), room: room(), messages: [] }));
    await findHeading('Maç akşamı');
    await user.click(screen.getByRole('link', { name: 'Odalarıma dön' }));
    await user.click(await screen.findByRole('link', { name: /Maç akşamı/ }));

    const again = await roomSocket();
    act(() => again.say({ type: 'hello', you: ADMIN.id, serverTime: Date.now(), room: room(), messages: [] }));
    await findHeading('Maç akşamı');
    act(() => again.end(4409));
    await findHeading('Oda kapatıldı');
    await user.click(screen.getByRole('link', { name: 'Odalarıma dön' }));
    expect(await screen.findByRole('link', { name: 'Özel oda kur' })).toBeInTheDocument();
    expect(screen.queryByText('Maç akşamı')).not.toBeInTheDocument();
  });

  it('puts a refused address back into the field', async () => {
    installFakeSocket();
    fakeServer().on('GET', '/rooms/:id', { body: { room: room() } });
    const { user } = renderApp('/watch/room/r1');
    await screen.findByText('Bağlanıyor…');
    const server = await roomSocket();
    act(() => server.say({ type: 'hello', you: ADMIN.id, serverTime: Date.now(), room: room(), messages: [] }));
    const field = await screen.findByRole('textbox', { name: 'Mesaj yaz' });
    await user.type(field, 'example.com/a.m3u8{Enter}');
    const { clientMsgId } = JSON.parse(server.sent[0] as string) as { clientMsgId: string };
    act(() => server.say({ type: 'error', code: 'validation_failed', fields: { text: 'not_allowed' }, clientMsgId }));
    expect(screen.getByText('Sohbette bağlantı, adres ya da parola paylaşılamaz.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Düzenle' }));
    expect(field).toHaveValue('example.com/a.m3u8');
    expect(field).toHaveFocus();
  });
});

describe('own account', () => {
  it('lists its open sessions and ends another one after asking', async () => {
    const tv = { ...SESSION.device, id: 'd-tv', name: 'Salon TV', platform: 'android-tv', current: false };
    const api = fakeServer({ role: 'user' })
      .on('GET', '/me/devices', { body: { devices: [SESSION.device, tv] } })
      .on('POST', '/me/devices/:id/revoke', { status: 204 });
    const { user } = renderApp('/watch/account');
    expect(await screen.findByText('Salon TV')).toBeInTheDocument();
    expect(screen.getByText('Bu cihaz')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /Yönetim paneli/ })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Kapat: Salon TV' }));
    const dialog = screen.getByRole('alertdialog', { name: 'Salon TV oturumu kapatılsın mı?' });
    await user.click(within(dialog).getByRole('button', { name: 'Oturumu kapat' }));
    await waitFor(() => expect(api.to('POST', '/me/devices/d-tv/revoke')).toHaveLength(1));
  });
});
