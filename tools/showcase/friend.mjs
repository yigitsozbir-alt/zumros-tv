#!/usr/bin/env node
// Plays the friend on a phone for the UI showcase's Watch Party shots: Yiğit, on the local
// Worker that tools/integration/local-server.sh starts. Local and CI use only, never production.
//
//   friend.mjs <server> <credentials file of provision.py>
//
// Reads one command per line and answers each with "ok", or "failed" and the reason:
//   request <code>             asks whoever shows this friend code to be friends
//   open <room name>           opens a room, invites the first friend and connects to it
//   say <text>                 writes in the room's chat
//   react <emoji>              sends a reaction
//   channel <guide id> <name>  changes the room's channel, as a friend's own TV would
//   close                      closes the room for everyone
// No address, token or password is printed.
import { randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { createInterface } from 'node:readline';

const [server, credentials] = process.argv.slice(2);
const { adminToken: token } = JSON.parse(readFileSync(credentials, 'utf8'));
const headers = { Authorization: `Bearer ${token}` };
const ANSWER_MS = 10_000;

let room = null;
let socket = null;
const waiting = new Set();

async function api(method, path, body) {
  const response = await fetch(`${server}/api/v1${path}`, {
    method,
    headers: { ...headers, ...(body ? { 'Content-Type': 'application/json' } : {}) },
    body: body && JSON.stringify(body),
  });
  const text = await response.text();
  if (!response.ok) throw new Error(`${method} ${path.split('/')[1]}: HTTP ${response.status} ${text.slice(0, 200)}`);
  return text ? JSON.parse(text) : {};
}

/** Resolves with the room's first message that `wanted` accepts; an error from the room rejects. */
function heard(wanted) {
  return new Promise((resolve, reject) => {
    const done = (settle, value) => {
      clearTimeout(timer);
      waiting.delete(listen);
      settle(value);
    };
    const listen = (message) => {
      if (message.type === 'error') done(reject, new Error(`the room answered ${message.code}`));
      else if (wanted(message)) done(resolve, message);
    };
    const timer = setTimeout(() => done(reject, new Error('the room did not answer')), ANSWER_MS);
    waiting.add(listen);
  });
}

async function send(message, wanted) {
  if (socket?.readyState !== WebSocket.OPEN) throw new Error('not connected to a room');
  const answer = heard(wanted);
  socket.send(JSON.stringify(message));
  await answer;
}

const commands = {
  request: (code) => api('POST', '/friends/requests', { code }),
  async open(name) {
    const { friends } = await api('GET', '/friends');
    if (friends.length === 0) throw new Error('there is no friend to invite');
    room = (await api('POST', '/rooms', { name, controlMode: 'members' })).room;
    await api('POST', `/rooms/${room.id}/invites`, { userId: friends[0].userId });
    socket = new WebSocket(`${server.replace(/^http/, 'ws')}/api/v1/rooms/${room.id}/live`, { headers });
    socket.addEventListener('message', (event) => {
      for (const listen of [...waiting]) listen(JSON.parse(event.data));
    });
    socket.addEventListener('error', () => {});
    await heard((message) => message.type === 'hello');
  },
  say(text) {
    const clientMsgId = randomUUID();
    return send({ type: 'chat', text, clientMsgId }, (m) => m.type === 'chat' && m.clientMsgId === clientMsgId);
  },
  react: (emoji) => send({ type: 'reaction', emoji }, (m) => m.type === 'reaction' && m.emoji === emoji),
  channel(rest) {
    const [, tvgId, name] = /^(\S+) (.+)$/.exec(rest) ?? [];
    return send({ type: 'channel', name, tvgId }, (m) => m.type === 'channel' && m.channel.tvgId === tvgId);
  },
  async close() {
    await api('POST', `/rooms/${room.id}/close`);
    room = null;
  },
};

for await (const line of createInterface({ input: process.stdin })) {
  const [, command, rest] = /^(\S+) ?(.*)$/.exec(line) ?? [];
  try {
    if (!Object.hasOwn(commands, command)) throw new Error('unknown command');
    await commands[command](rest);
    console.log('ok');
  } catch (error) {
    console.log(`failed ${error.message.replaceAll('\n', ' ')}`);
  }
}
process.exit(0);
