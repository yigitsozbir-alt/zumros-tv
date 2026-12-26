import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Room } from '../lib/types';
import { FakeApi, error, installFakeApi } from '../test/fakeApi';
import { FakeSocket, installFakeSocket, lastSocket as last } from '../test/fakeSocket';
import { RoomLive } from './live';

const ROOM: Room = {
  id: 'room-1',
  name: 'Cuma gecesi',
  ownerId: 'u-yigit',
  controlMode: 'members',
  expiresAt: 1_800_050_000_000,
  channel: null,
  rev: 0,
  channelBy: null,
  members: [{ userId: 'u-yigit', name: 'Yiğit', role: 'owner', online: true }],
};
const NOW = 1_800_000_000_000;

const hello = (messages: unknown[] = []) => ({ type: 'hello', you: 'u-yigit', serverTime: NOW, room: ROOM, messages });
const sentChats = (socket: FakeSocket) =>
  socket.sent.filter((s) => s !== 'ping').map((s) => JSON.parse(s) as { type: string; text?: string; clientMsgId?: string });

const TICKET = '/rooms/room-1/live-ticket';
const settle = () => vi.advanceTimersByTimeAsync(0);

let live: RoomLive;
let server: FakeApi;
beforeEach(async () => {
  vi.useFakeTimers({ now: NOW });
  installFakeSocket();
  let made = 0;
  server = new FakeApi().on('POST', TICKET, () => ({ status: 201, body: { ticket: `ticket.${++made}`, expiresAt: NOW + 30_000 } }));
  installFakeApi(server);
  live = new RoomLive('room-1');
  live.start();
  await settle();
});
afterEach(() => {
  live.stop();
  vi.useRealTimers();
});

describe('RoomLive', () => {
  it('connects to its own host and shows the room and the messages it is given', () => {
    expect(last().url).toBe('ws://localhost:3000/api/v1/rooms/room-1/live');
    // Safari can leave the cookie out of a WebSocket request; the ticket stands in for it.
    expect(last().protocols).toEqual(['zumros.room.v1', 'ticket.1']);
    expect(live.snapshot().status).toBe('connecting');
    last().say(hello([{ id: 'm1', userId: 'u-zumra', text: 'Merhaba', at: NOW, clientMsgId: 'c1' }]));
    expect(live.snapshot()).toMatchObject({ status: 'open', you: 'u-yigit', room: { name: 'Cuma gecesi' } });
    expect(live.snapshot().lines).toMatchObject([{ text: 'Merhaba', state: 'sent' }]);
  });

  it('shows a message at once and once only when the server repeats it', () => {
    last().say(hello());
    live.say('Selam');
    const [message] = sentChats(last());
    expect(live.snapshot().lines).toMatchObject([{ text: 'Selam', state: 'sending' }]);
    const echo = { type: 'chat', id: 'm1', userId: 'u-yigit', text: 'Selam', at: NOW, clientMsgId: message?.clientMsgId };
    last().say(echo);
    last().say(echo);
    expect(live.snapshot().lines).toMatchObject([{ id: 'm1', text: 'Selam', state: 'sent' }]);
  });

  it('says at once that the connection is gone when the device goes offline, and returns with it', async () => {
    last().say(hello());
    const first = last();
    window.dispatchEvent(new Event('offline'));
    expect(live.snapshot().status).toBe('lost');
    expect(first.readyState).toBe(FakeSocket.CLOSED);
    last().end(1006);
    window.dispatchEvent(new Event('online'));
    await settle();
    last().say(hello());
    expect(live.snapshot().status).toBe('open');
  });

  it('keeps what was written while the connection was away and sends it once after it is back', async () => {
    last().say(hello());
    last().end(1006);
    expect(live.snapshot().status).toBe('lost');
    live.say('Yoldayım');
    await vi.advanceTimersByTimeAsync(1_000);
    expect(FakeSocket.all).toHaveLength(2);
    expect(last().protocols).toEqual(['zumros.room.v1', 'ticket.2']);
    expect(sentChats(last())).toEqual([]);
    last().say(hello());
    expect(sentChats(last())).toMatchObject([{ type: 'chat', text: 'Yoldayım' }]);
  });

  it('does not send again what the server already has', async () => {
    last().say(hello());
    live.say('Selam');
    const id = sentChats(last())[0]?.clientMsgId;
    last().end(1006);
    await vi.advanceTimersByTimeAsync(1_000);
    last().say(hello([{ id: 'm1', userId: 'u-yigit', text: 'Selam', at: NOW, clientMsgId: id }]));
    expect(sentChats(last())).toEqual([]);
    expect(live.snapshot().lines).toMatchObject([{ id: 'm1', state: 'sent' }]);
  });

  it('marks a message the room refuses, one sent too fast and one nobody answered', () => {
    last().say(hello());
    for (const text of ['http://example.com', 'hızlı', 'kayıp']) live.say(text);
    const [link, fast] = sentChats(last());
    last().say({ type: 'error', code: 'validation_failed', fields: { text: 'not_allowed' }, clientMsgId: link?.clientMsgId });
    last().say({ type: 'error', code: 'rate_limited', clientMsgId: fast?.clientMsgId });
    vi.advanceTimersByTime(10_000);
    expect(live.snapshot().lines.map((l) => l.state)).toEqual(['refused', 'slow', 'failed']);
    live.retry(live.snapshot().lines[2]?.clientMsgId as string);
    expect(sentChats(last())).toHaveLength(4);
  });

  it('waits longer after each failed attempt and tries at once when asked', async () => {
    const waits: number[] = [];
    for (let i = 0; i < 6; i++) {
      const count = FakeSocket.all.length;
      last().end(1006);
      await vi.advanceTimersByTimeAsync(0);
      let waited = 0;
      while (FakeSocket.all.length === count) {
        await vi.advanceTimersByTimeAsync(500);
        waited += 500;
      }
      waits.push(waited);
    }
    expect(waits).toEqual([1_000, 2_000, 4_000, 8_000, 15_000, 15_000]);
    const count = FakeSocket.all.length;
    last().end(1006);
    live.wake();
    live.wake();
    await settle();
    expect(FakeSocket.all).toHaveLength(count + 1);
  });

  it.each([
    [4404, 'removed'],
    [4408, 'replaced'],
    [4409, 'closed'],
  ])('stops for good on close code %i', async (code, ending) => {
    last().say(hello());
    last().end(code);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(live.snapshot()).toMatchObject({ status: 'ended', ending });
    expect(FakeSocket.all).toHaveLength(1);
  });

  it('says that the time was up when a room closes after its last hour', () => {
    last().say({ ...hello(), room: { ...ROOM, expiresAt: NOW + 1_000 } });
    vi.advanceTimersByTime(1_000);
    last().end(4409);
    expect(live.snapshot().ending).toBe('expired');
  });

  it.each([
    [404, 'not_found', 'removed'],
    [409, 'room_closed', 'closed'],
    [401, 'unauthorized', 'session'],
  ])('stops when a %i says that the room is not there for it', async (status, code, ending) => {
    server.on('POST', TICKET, error(status, code));
    last().end(1006);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(live.snapshot()).toMatchObject({ status: 'ended', ending });
    expect(FakeSocket.all).toHaveLength(1);
    expect(server.to('POST', TICKET)).toHaveLength(2);
  });

  it('asks for a ticket again after a failure, and waits when told that it asks too often', async () => {
    const fail = (status: number, code: string) => server.on('POST', TICKET, error(status, code));
    fail(500, 'internal');
    last().end(1006);
    await vi.advanceTimersByTimeAsync(1_000);
    expect(live.snapshot().status).toBe('connecting');
    fail(429, 'rate_limited');
    await vi.advanceTimersByTimeAsync(2_000);
    const asked = server.to('POST', TICKET).length;
    await vi.advanceTimersByTimeAsync(14_000);
    expect(server.to('POST', TICKET)).toHaveLength(asked);
    server.on('POST', TICKET, { status: 201, body: { ticket: 'ticket.late', expiresAt: NOW } });
    await vi.advanceTimersByTimeAsync(1_000);
    last().say(hello());
    expect(live.snapshot().status).toBe('open');
  });

  it('gives up on an attempt that nobody answers and starts another', async () => {
    const silent = last();
    await vi.advanceTimersByTimeAsync(10_000 + 1_000);
    expect(silent.readyState).toBe(FakeSocket.CLOSED);
    expect(FakeSocket.all).toHaveLength(2);
    last().say(hello());
    await vi.advanceTimersByTimeAsync(20_000);
    expect(live.snapshot().status).toBe('open');
    expect(FakeSocket.all).toHaveLength(2);
  });

  it('opens nothing after it was stopped while it waited for a ticket', async () => {
    last().end(1006);
    vi.advanceTimersByTime(1_000);
    live.stop();
    await settle();
    expect(FakeSocket.all).toHaveLength(1);
  });

  it('notices a connection that died in silence', async () => {
    last().say(hello());
    vi.advanceTimersByTime(25_000);
    expect(last().sent).toEqual(['ping']);
    last().say('pong');
    await vi.advanceTimersByTimeAsync(25_000 + 8_000);
    expect(live.snapshot().status).toBe('lost');
    expect(FakeSocket.all).toHaveLength(2);
  });

  it('follows the channel and never goes back to an older one', () => {
    last().say(hello());
    last().say({ type: 'channel', channel: { name: 'Örnek Spor' }, rev: 2, userId: 'u-zumra', at: NOW });
    last().say({ type: 'channel', channel: { name: 'Örnek Haber' }, rev: 1, userId: 'u-zumra', at: NOW });
    expect(live.snapshot().room).toMatchObject({ channel: { name: 'Örnek Spor' }, rev: 2, channelBy: 'u-zumra' });
  });

  it('keeps who is online when an answer over HTTP, which does not know it, brings the room', () => {
    const zed = { userId: 'u-zed', name: 'Zed', role: 'member' as const };
    last().say({ ...hello(), room: { ...ROOM, members: [...ROOM.members, { ...zed, online: true }] } });
    const [owner] = ROOM.members;
    live.setRoom({ ...ROOM, name: 'Yeni ad', members: [{ ...(owner as Room['members'][0]), online: undefined }, zed, { ...zed, userId: 'u-lin' }] });
    expect(live.snapshot().room).toMatchObject({ name: 'Yeni ad', members: [{ online: true }, { userId: 'u-zed', online: true }, { userId: 'u-lin' }] });
    expect(live.snapshot().room?.members[2]?.online).toBeFalsy();
  });

  it('lets go of old messages in a long talk, and of none that is not sent', () => {
    last().say(hello());
    live.say('Bekliyor');
    for (let i = 1; i <= 700; i++) {
      last().say({ type: 'chat', id: `m${i}`, userId: 'u-zed', text: `Mesaj ${i}`, at: NOW + i, clientMsgId: `z${i}` });
      const { lines } = live.snapshot();
      expect(lines.length).toBeLessThanOrEqual(300);
      expect(lines.slice(-2)).toMatchObject([{ text: `Mesaj ${i}` }, { text: 'Bekliyor', state: 'sending' }]);
    }
    expect(live.snapshot().lines.length).toBeGreaterThanOrEqual(200);
  });

  it('shows at most six reactions, each for a moment', () => {
    last().say(hello());
    for (let i = 0; i < 8; i++) last().say({ type: 'reaction', userId: 'u-zumra', emoji: '🔥', at: NOW });
    expect(live.snapshot().reactions).toHaveLength(6);
    vi.advanceTimersByTime(3_000);
    expect(live.snapshot().reactions).toEqual([]);
  });
});
