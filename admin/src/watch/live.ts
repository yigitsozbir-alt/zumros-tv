import { api, isApiError } from '../lib/api';
import type { ChatMessage, Room, RoomEvent } from '../lib/types';

export type LiveStatus = 'connecting' | 'open' | 'lost' | 'ended';
/** Why this page no longer follows the room. */
export type Ending = 'closed' | 'expired' | 'removed' | 'replaced' | 'session';
/** `refused`: the text may not be shared; `slow`: too many at once; `failed`: no answer came. */
export type LineState = 'sent' | 'sending' | 'refused' | 'slow' | 'failed';

export interface Line extends ChatMessage {
  state: LineState;
}

export interface ShownReaction {
  key: number;
  userId: string;
  emoji: string;
}

export interface LiveState {
  status: LiveStatus;
  ending: Ending | null;
  room: Room | null;
  you: string | null;
  lines: Line[];
  reactions: ShownReaction[];
  /** True for a moment after the server asked for fewer reactions. */
  slow: boolean;
}

/** The server's close codes (docs/api.md §4.5). */
const ENDINGS: Record<number, Ending> = { 4401: 'session', 4404: 'removed', 4408: 'replaced', 4409: 'closed' };
const TOO_MANY = 4429;
/** The room's protocol, offered with a ticket as a second one (docs/api.md §4.5). */
const PROTOCOL = 'zumros.room.v1';

const RETRY_MS = [1_000, 2_000, 4_000, 8_000];
const LONGEST_RETRY_MS = 15_000;
/** From asking for a ticket to the room's first message. */
const OPENING_MS = 10_000;
const PING_MS = 25_000;
const PONG_MS = 8_000;
const ECHO_MS = 10_000;
const REACTION_MS = 1_600;
const SLOW_MS = 3_000;
const MAX_REACTIONS = 6;
/** A talk longer than the second is cut to the first, so that not every message moves the page. */
const KEPT_LINES = 400;
const MAX_LINES = 500;

export function liveUrl(roomId: string): string {
  const url = new URL(`/api/v1/rooms/${encodeURIComponent(roomId)}/live`, window.location.href);
  url.protocol = url.protocol === 'http:' ? 'ws:' : 'wss:';
  return url.href;
}

/**
 * One page's connection to a room. It reconnects by itself, keeps what was typed while the
 * connection was away and sends it once, and stops for good when the room says so.
 */
export class RoomLive {
  private state: LiveState = {
    status: 'connecting',
    ending: null,
    room: null,
    you: null,
    lines: [],
    reactions: [],
    slow: false,
  };
  private readonly listeners = new Set<() => void>();
  private readonly timers = new Map<string, ReturnType<typeof setTimeout>>();
  private socket: WebSocket | null = null;
  private attempt = 0;
  /** Rises whenever a connection or an attempt ends, so that its late answers count for nothing. */
  private turn = 0;
  private reactionKey = 0;
  /** The server's clock minus this device's. */
  private skew = 0;

  constructor(private readonly roomId: string) {}

  readonly subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  };

  readonly snapshot = (): LiveState => this.state;

  start(): void {
    this.attempt = 0;
    window.addEventListener('online', this.wake);
    window.addEventListener('offline', this.lose);
    document.addEventListener('visibilitychange', this.onVisible);
    this.set({ status: this.state.room ? 'lost' : 'connecting', ending: null });
    this.connect();
  }

  stop(): void {
    window.removeEventListener('online', this.wake);
    window.removeEventListener('offline', this.lose);
    document.removeEventListener('visibilitychange', this.onVisible);
    this.drop();
  }

  /** Tries again now instead of waiting for the next attempt; checks a connection that looks open. */
  readonly wake = (): void => {
    if (this.state.status === 'lost' || this.state.status === 'connecting') {
      if (!this.timers.has('opening')) this.connect();
    } else if (this.state.status === 'open') {
      this.ping();
    }
  };

  say(text: string): void {
    const clientMsgId = newId();
    const line: Line = {
      id: `local-${clientMsgId}`,
      userId: this.state.you ?? '',
      text,
      at: Date.now() + this.skew,
      clientMsgId,
      state: 'sending',
    };
    this.set({ lines: [...this.state.lines, line] });
    this.transmit(line);
  }

  retry(clientMsgId: string): void {
    const line = this.state.lines.find((l) => l.clientMsgId === clientMsgId);
    if (!line) return;
    this.mark(clientMsgId, 'sending');
    this.transmit(line);
  }

  discard(clientMsgId: string): void {
    this.set({ lines: this.state.lines.filter((l) => l.clientMsgId !== clientMsgId) });
  }

  react(emoji: string): void {
    if (this.state.status === 'open' && !this.state.slow) this.put({ type: 'reaction', emoji });
  }

  /** What an HTTP answer said about the room, until the room's own message arrives. */
  setRoom(room: Room): void {
    const before = this.state.room;
    if (before === null || room.rev >= before.rev) this.set({ room: withPresenceOf(room, before) });
  }

  /**
   * Safari can leave the session cookie out of a WebSocket request, and tells a page nothing about
   * a refused one. So the page asks for a ticket over HTTP first: that request carries the session,
   * and its refusal says why.
   */
  private connect(): void {
    this.drop();
    const turn = this.turn;
    this.after('opening', OPENING_MS, () => this.again());
    api.liveTicket(this.roomId).then(
      ({ ticket }) => {
        if (turn === this.turn) this.open(ticket);
      },
      (error: unknown) => {
        if (turn === this.turn) this.refused(error);
      },
    );
  }

  private open(ticket: string): void {
    const socket = new WebSocket(liveUrl(this.roomId), [PROTOCOL, ticket]);
    this.socket = socket;
    socket.onmessage = (event) => {
      if (socket === this.socket && typeof event.data === 'string') this.receive(event.data);
    };
    socket.onclose = (event) => {
      if (socket === this.socket) this.closed(event.code);
    };
  }

  private drop(): void {
    this.turn += 1;
    for (const timer of this.timers.values()) clearTimeout(timer);
    this.timers.clear();
    const socket = this.socket;
    this.socket = null;
    if (socket && socket.readyState <= WebSocket.OPEN) socket.close();
    if (this.state.reactions.length > 0 || this.state.slow) this.set({ reactions: [], slow: false });
  }

  private closed(code: number): void {
    const ending = ENDINGS[code];
    if (!ending) return this.again(code === TOO_MANY);
    this.end(ending);
    // Any request does: the page answers a 401 by going back to sign-in.
    if (ending === 'session') void api.room(this.roomId).catch(() => undefined);
  }

  private refused(error: unknown): void {
    if (isApiError(error, 'not_found')) return this.end('removed');
    if (isApiError(error, 'room_closed')) return this.end('closed');
    if (isApiError(error, 'unauthorized')) return this.end('session');
    this.again(isApiError(error, 'rate_limited'));
  }

  private again(slowly = false): void {
    this.drop();
    this.set({ status: this.state.room ? 'lost' : 'connecting' });
    const wait = slowly ? LONGEST_RETRY_MS : (RETRY_MS[this.attempt] ?? LONGEST_RETRY_MS);
    this.attempt += 1;
    this.after('retry', wait, () => this.connect());
  }

  private end(ending: Ending): void {
    this.drop();
    const { room } = this.state;
    const expired = ending === 'closed' && room !== null && room.expiresAt <= Date.now() + this.skew;
    this.set({ status: 'ended', ending: expired ? 'expired' : ending });
  }

  private receive(data: string): void {
    this.cancel('pong');
    if (data === 'pong') return;
    let event: RoomEvent;
    try {
      event = JSON.parse(data) as RoomEvent;
    } catch {
      return;
    }
    switch (event.type) {
      case 'hello': {
        this.cancel('opening');
        this.attempt = 0;
        this.skew = event.serverTime - Date.now();
        const known = new Set(event.messages.map((m) => m.clientMsgId));
        const waiting = this.state.lines.filter((l) => l.state !== 'sent' && !known.has(l.clientMsgId));
        this.set({
          status: 'open',
          room: event.room,
          you: event.you,
          lines: [...event.messages.map((m): Line => ({ ...m, state: 'sent' })), ...waiting],
        });
        for (const line of waiting) if (line.state === 'sending') this.transmit(line);
        this.schedulePing();
        break;
      }
      case 'room':
        this.set({ room: event.room });
        break;
      case 'chat': {
        const { type: _type, ...message } = event;
        this.cancel(`echo-${message.clientMsgId}`);
        const line: Line = { ...message, state: 'sent' };
        const at = this.state.lines.findIndex((l) => l.id === line.id || l.clientMsgId === line.clientMsgId);
        const lines = at < 0 ? this.state.lines : this.state.lines.filter((_, i) => i !== at);
        const all = [...lines, line].sort(byTime);
        this.set({ lines: all.length > MAX_LINES ? all.slice(-KEPT_LINES) : all });
        break;
      }
      case 'reaction': {
        const key = ++this.reactionKey;
        const shown = { key, userId: event.userId, emoji: event.emoji };
        this.set({ reactions: [...this.state.reactions, shown].slice(-MAX_REACTIONS) });
        this.after(`reaction-${key}`, REACTION_MS, () =>
          this.set({ reactions: this.state.reactions.filter((r) => r.key !== key) }),
        );
        break;
      }
      case 'channel':
        if (this.state.room && event.rev >= this.state.room.rev) {
          this.set({ room: { ...this.state.room, channel: event.channel, rev: event.rev, channelBy: event.userId } });
        }
        break;
      case 'error':
        if (event.clientMsgId) {
          this.cancel(`echo-${event.clientMsgId}`);
          this.mark(event.clientMsgId, event.code === 'rate_limited' ? 'slow' : 'refused');
        } else if (event.code === 'rate_limited') {
          this.set({ slow: true });
          this.after('slow', SLOW_MS, () => this.set({ slow: false }));
        }
        break;
    }
  }

  private transmit(line: Line): void {
    if (this.state.status !== 'open') return; // Sent after the next hello.
    this.put({ type: 'chat', text: line.text, clientMsgId: line.clientMsgId });
    this.after(`echo-${line.clientMsgId}`, ECHO_MS, () => this.mark(line.clientMsgId, 'failed'));
  }

  private mark(clientMsgId: string, state: LineState): void {
    this.set({ lines: this.state.lines.map((l) => (l.clientMsgId === clientMsgId && l.state !== 'sent' ? { ...l, state } : l)) });
  }

  private readonly onVisible = (): void => {
    if (document.visibilityState === 'visible') this.wake();
  };

  private schedulePing(): void {
    this.after('ping', PING_MS, () => {
      this.ping();
      this.schedulePing();
    });
  }

  /** A connection a phone lost while asleep still looks open; no answer means it is gone. */
  private ping(): void {
    if (this.socket?.readyState !== WebSocket.OPEN || this.timers.has('pong')) return;
    this.socket.send('ping');
    this.after('pong', PONG_MS, this.lose);
  }

  private readonly lose = (): void => {
    if (this.state.status !== 'open') return;
    this.set({ status: 'lost' });
    this.connect();
  };

  private put(message: unknown): void {
    if (this.socket?.readyState === WebSocket.OPEN) this.socket.send(JSON.stringify(message));
  }

  private after(name: string, ms: number, run: () => void): void {
    this.cancel(name);
    this.timers.set(
      name,
      setTimeout(() => {
        this.timers.delete(name);
        run();
      }, ms),
    );
  }

  private cancel(name: string): void {
    const timer = this.timers.get(name);
    if (timer !== undefined) clearTimeout(timer);
    this.timers.delete(name);
  }

  private set(next: Partial<LiveState>): void {
    this.state = { ...this.state, ...next };
    for (const listener of [...this.listeners]) listener();
  }
}

/** An HTTP answer does not say who is online; what the live connection said last still holds. */
function withPresenceOf(room: Room, before: Room | null): Room {
  if (before?.id !== room.id) return room;
  const online = new Set(before.members.filter((m) => m.online).map((m) => m.userId));
  return { ...room, members: room.members.map((m) => (online.has(m.userId) ? { ...m, online: true } : m)) };
}

/** Sent messages in the server's order; the ones still on their way stay last. */
function byTime(a: Line, b: Line): number {
  if ((a.state === 'sent') !== (b.state === 'sent')) return a.state === 'sent' ? -1 : 1;
  return a.at - b.at;
}

function newId(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  return [...bytes].map((b) => b.toString(16).padStart(2, '0')).join('');
}
