#!/usr/bin/env node
// Rehearses going live and going back, on this machine and with made-up data only: the version
// that is live now, the copy of its database, the migrations, the new version, the way back to
// the old code, and a restore after an accident. It runs the real deploy script, the real Worker
// and D1's own engine; wrangler.mjs plays the Cloudflare account and says what it does not play.
//
//   node tools/rehearsal/rehearse.mjs [<results file>]
//
// Two rehearsals run side by side, each with its own account: going live and going back, and the
// restore. Needs Node.js 22 and `npm ci` in server/. Rehearses what is committed.
//
//   node tools/rehearsal/rehearse.mjs --cloudflare
//
// does what the file on-cloudflare says, on the Cloudflare account wrangler is signed in to, with
// a Worker and databases of its own (docs/deployment.md, "Rehearsing on Cloudflare"): the same
// rehearsals, one after the other, or removing what they left there. A rehearsal never removes
// what is left at its end, and does not begin on top of what another one left.
import { spawn, spawnSync } from "node:child_process";
import { pbkdf2Sync, randomBytes } from "node:crypto";
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, symlinkSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { contents, differences } from "../../server/scripts/copy.mjs";
import { foreign, tryLock } from "./apart.mjs";
import { listen, send } from "./client.mjs";
import { STYLE, masked, page, passed, summary } from "./report.mjs";
import { beside } from "./tables.mjs";

const repo = fileURLToPath(new URL("../..", import.meta.url));
const live = readFileSync(join(repo, "tools/rehearsal/live-version"), "utf8").trim();
const cloudflare = process.argv[2] === "--cloudflare";
const wish = cloudflare ? /^\w+$/m.exec(readFileSync(join(repo, "tools/rehearsal/on-cloudflare"), "utf8"))?.[0] : "rehearse";
const only = cloudflare ? "cloudflare" : process.argv[2] === "--only" ? process.argv[3] : null;
const work = mkdtempSync(join(tmpdir(), "zumros-rehearsal-"));
const cloud = join(work, "cloud");
const port = { restore: "8795", cloudflare: "8797" }[only] ?? "8796";
const settings = readFileSync(join(repo, "server/wrangler.toml"), "utf8");
const liveName = /^name = "(.+)"$/m.exec(settings)[1];
const trial = `${liveName}-prova`;
const shim = join(repo, "tools/rehearsal/wrangler.mjs");

/** An account on the free plan has room for ten databases, and the live one is among them. */
const ROOM = 10;
const MOST = 5;
/** Cloudflare ends a build after 20 minutes, without a summary; before this script it fetches wrangler. */
const LAST_CHECK_MINUTES = 16;

const PARTS = {
  apart: ["apart", "Apart from the live project"],
  today: ["setup", `Today's version (${live.slice(0, 7)}), with data`],
  half: ["backup", "A copy that is not whole"],
  copy: ["backup", "The whole copy, by a deploy that then fails"],
  migrations: ["migration", "The migrations of that deploy, under the code that is live"],
  update: ["update", "The new version"],
  back: ["rollback", "Back to the old code, on the data the new version left"],
  forward: ["rollback", "Forward again"],
  accident: ["restore", "An accident, and the restore"],
  gone: ["restore", "The live database itself is gone; the oldest copy, from before the migrations"],
  time: ["time", "Time Travel"],
  rest: ["apart", "What is not the rehearsal's is as it was"],
};
const thereAndBack = ["today", "half", "copy", "migrations", "update", "back", "forward"];
const PLANS = {
  "going-back": ["apart", ...thereAndBack],
  restore: ["today", "update", "accident", "gone"],
  cloudflare: ["apart", ...thereAndBack, "accident", "gone", ...(cloudflare ? ["time"] : []), "rest"],
};

const started = Date.now();
const secondsSince = (from) => Math.round((Date.now() - from) / 1000);
const parts = (PLANS[only] ?? []).map((key) => ({ key, area: PARTS[key][0], name: PARTS[key][1], begun: false, ended: false }));
const results = [];
const skipped = [];
/** What each restored database was compared with, and how they stood. */
const compared = [];
let part = null;
let partStarted = 0;

const hidden = (text) => masked(text, [process.env.CLOUDFLARE_API_TOKEN, process.env.CLOUDFLARE_ACCOUNT_ID]);
const log = [];
function say(text) {
  log.push(hidden(text));
  console.log(log.at(-1));
}
/** Ends the rehearsal where it is; its message is for the owner. */
class Stopped extends Error {}
/** The same, before anything was touched. */
class Untouched extends Stopped {}

function start(key) {
  end();
  part = parts.find((each) => each.key === key);
  part.begun = true;
  partStarted = Date.now();
  say(`\n${part.name}`);
}
function end() {
  if (part === null) return;
  part.ended = true;
  part = null;
  say(`     ${secondsSince(partStarted)} s`);
}
const check = (name, ok, got = "") => {
  results.push({ area: part.area, part: part.name, name, ok });
  say(`${ok ? "ok  " : "FAIL"} ${name}${ok ? "" : `  -> ${JSON.stringify(got)?.slice(0, 600)}`}`);
  if (cloudflare && secondsSince(started) > LAST_CHECK_MINUTES * 60) {
    throw new Stopped(`${LAST_CHECK_MINUTES} dakika doldu; Cloudflare derlemeyi 20 dakikada keser.`);
  }
};
/** A check before anything is touched; without it nothing will be. */
function need(name, ok, otherwise, got) {
  check(name, ok, got);
  if (!ok) throw new Untouched(`${otherwise} Hiçbir şeye dokunulmadı.`);
}
function skip(name, why) {
  skipped.push({ name, why });
  say(`skip ${name}`);
}
const same = (name, a, b) => {
  const paths = Object.keys(a).filter((key) => JSON.stringify(a[key]) !== JSON.stringify(b[key]));
  check(name, paths.length === 0, paths.map((path) => [path, a[path], b[path]]));
};

function run(command, args, options = {}) {
  const result = spawnSync(command, args, { encoding: "utf8", maxBuffer: 1 << 30, ...options });
  return { status: result.status, output: `${result.stdout ?? ""}${result.stderr ?? ""}` };
}
/** The same, while other things go on. */
function alongside(command, args, options = {}) {
  return new Promise((resolve) => {
    const child = spawn(command, args, { stdio: ["ignore", "pipe", "pipe"], ...options });
    let output = "";
    for (const stream of [child.stdout, child.stderr]) stream.setEncoding("utf8").on("data", (piece) => (output += piece));
    child.on("close", (status) => resolve({ status, output }));
  });
}
/** Its standard output; what it says to a person, it says on the other one. */
function must(command, args, options = {}) {
  const result = spawnSync(command, args, { encoding: "utf8", maxBuffer: 1 << 30, ...options });
  if (result.status !== 0) throw new Error(`${command} ${args.join(" ")}: ${result.stdout}${result.stderr}`.slice(-2000));
  return result.stdout;
}
const pause = (seconds) => new Promise((resolve) => setTimeout(resolve, seconds * 1000));
const git = (...args) => must("git", ["-C", repo, ...args]);

/** A checkout of `version`, ready to deploy. The panel's pages are not part of the rehearsal. */
function checkout(name, version) {
  const tree = join(work, name);
  git("worktree", "add", "--quiet", "--detach", tree, version);
  return tree;
}
function ready(tree) {
  rename(tree);
  symlinkSync(join(repo, "server/node_modules"), join(tree, "server/node_modules"));
  mkdirSync(join(tree, "admin/dist"), { recursive: true });
  writeFileSync(join(tree, "admin/dist/index.html"), "<!doctype html><title>Rehearsal</title>");
  return tree;
}
/** The rehearsal's own Worker and database, never the live ones. The live version's script names the database itself. */
function rename(tree) {
  for (const [file, named] of [["server/wrangler.toml", /^((?:database_)?name = )"(.+)"$/gm], ["server/scripts/deploy.mjs", /("apply", )"(.+)"(?=, "--remote")/g]]) {
    const text = readFileSync(join(tree, file), "utf8");
    writeFileSync(join(tree, file), text.replace(named, (all, before, name) => (name === liveName ? `${before}"${trial}"` : all)));
  }
}

const cloudEnv = (extra = {}) => ({
  ...process.env,
  NODE_NO_WARNINGS: "1",
  ZUMROS_CLOUD: cloud,
  ZUMROS_CLOUD_NAME: trial,
  ZUMROS_CLOUD_PORT: port,
  ZUMROS_CLOUD_REAL: cloudflare ? "1" : "0",
  ZUMROS_WRANGLER: shim,
  ...extra,
});
let deploys = 0;
let mostDatabases = 0;
/** Every database there was after a deploy. Only a deploy makes any. */
const made = new Set();
/** What Cloudflare's build runs after a merge. */
async function deploy(tree, extra) {
  const mark = `Rehearsal, deploy ${++deploys}`;
  writeFileSync(join(tree, "admin/dist/index.html"), `<!doctype html><title>${mark}</title>`);
  const result = run(process.execPath, ["scripts/deploy.mjs"], { cwd: join(tree, "server"), env: cloudEnv(extra) });
  inAccount = null;
  if (result.status === 0) await everywhere(mark);
  if (only === "cloudflare") {
    mostDatabases = Math.max(mostDatabases, databases().length);
    for (const name of databases()) made.add(name);
  }
  const lines = result.output.split("\n").filter((line) => /copy|copies|Copy|Restored|stopping|Tried|not deployed|asking again/.test(line));
  // Of a deploy that stopped on Cloudflare every word may matter.
  for (const line of cloudflare && result.status !== 0 ? result.output.trim().split("\n").slice(-60) : lines) say(`     ${line}`);
  return result;
}
/** A deploy that has to go live: without it nothing that follows says anything. */
async function deployed(name, tree, { extra, also = () => true } = {}) {
  const result = await deploy(tree, extra);
  check(name, result.status === 0 && also(result.output), result.output.slice(-600));
  if (result.status !== 0) throw new Stopped("Bu gönderim canlıya çıkmadı; ondan sonrası denenmedi.");
  return result;
}
/** Waits until the version just deployed is the one that answers. Cloudflare's machines do not all change at once. */
async function everywhere(mark) {
  const from = Date.now();
  for (let inARow = 0; inARow < (cloudflare ? 5 : 1); ) {
    if (secondsSince(from) > 180) throw new Stopped("Yeni yüklenen sürüm 3 dakika içinde cevap vermedi.");
    const answer = await send("GET", address()).catch(() => null);
    inARow = answer?.text.includes(mark) ? inARow + 1 : 0;
    await pause(cloudflare ? 1 : 0.1);
  }
}
const account = (tree, ...args) => must(shim, args, { cwd: join(tree, "server"), env: cloudEnv() });
/** Asked for again only after something may have changed it. */
let inAccount = null;
const listed = () => (inAccount ??= JSON.parse(account(join(work, "next"), "d1", "list", "--json")));
const databases = () => listed().map((database) => database.name).sort();
const backups = () => databases().filter((name) => /-backup-/.test(name));
function drop(tree, names) {
  inAccount = null;
  for (const name of names) account(tree, "d1", "delete", name, "-y");
}
const address = () => readFileSync(join(cloud, "address"), "utf8");
const configured = (tree) => /^database_name = "(.+)"$/m.exec(readFileSync(join(tree, "server/wrangler.toml"), "utf8"))[1];
const ask = (tree, name) => (statements) =>
  JSON.parse(account(tree, "d1", "execute", name, "--remote", "--json", "--command", statements.join("; "))).map((answer) => answer.results);

async function call(method, path, { body, token, cookie, headers = {} } = {}) {
  const text = body === undefined ? "" : JSON.stringify(body);
  const server = address();
  const answer = await send(method, `${server}/api/v1${path}`, {
    text,
    headers: {
      ...(body === undefined ? {} : { "Content-Type": "application/json", "Content-Length": Buffer.byteLength(text) }),
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(cookie ? { Cookie: cookie, "X-Zumros-Csrf": "1", Origin: server } : {}),
      ...headers,
    },
  });
  return { status: answer.status, json: parsed(answer.text), headers: answer.headers };
}
/** Cloudflare's own error pages are not JSON. */
function parsed(text) {
  try {
    return text === "" ? null : JSON.parse(text);
  } catch {
    return { notJson: text.slice(0, 200) };
  }
}
const want = (name, response, status) => {
  check(`${name}: ${status}`, response.status === status, [response.status, response.json]);
  return response.json;
};
const derive = (password, salt, iterations) => pbkdf2Sync(password, salt, iterations, 32, "sha256").toString("base64");
const setupOf = (password) => {
  const salt = randomBytes(16);
  return { salt: salt.toString("base64"), iterations: 600000, authKey: derive(password, salt, 600000) };
};
const state = { passwords: { yigit: randomBytes(12).toString("hex"), zumra: randomBytes(12).toString("hex") }, sources: [] };
async function login(username, client, device) {
  const { json } = await call("POST", "/auth/prelogin", { body: { username } });
  const authKey = derive(state.passwords[username], Buffer.from(json.kdf.salt, "base64"), json.kdf.iterations);
  return call("POST", "/auth/login", { body: { username, authKey, client, device } });
}
const cookieOf = (response) => (response.headers["set-cookie"]?.[0] ?? "").split(";")[0];
const browser = { name: "Demo browser", platform: "web", appVersion: "web" };

/** A TV shows a code, the administrator approves it for Zümra's account, the TV opens. */
async function pairTv(name) {
  const secret = randomBytes(32).toString("base64");
  const { pairing } = want(`${name} shows a code`, await call("POST", "/pairing", { body: { secret, client: "android", device: { name, platform: "android-tv", appVersion: "0.2.0" } } }), 201);
  want("the administrator approves it", await call("POST", "/admin/pairings", { token: state.yigitTv, body: { code: pairing.code, userId: state.zumraId } }), 200);
  return want(`${name} opens`, await call("POST", `/pairing/${pairing.id}/claim`, { body: { secret } }), 200);
}

/** Everything an installed app gets, without the values that move by themselves. */
async function view(token, { revisions = true } = {}) {
  const moving = ["serverTime", "lastSeenAt", "requestId", ...(revisions ? [] : ["revision", "rev", "updatedAt"])];
  const out = {};
  for (const path of ["/me", "/catalog", "/me/settings", "/me/devices", "/me/history?limit=50", ...state.sources.map((id) => `/me/lineups/${id}`)]) {
    const response = await call("GET", path, { token });
    const dropped = path.startsWith("/me/history") ? [...moving, "id"] : moving;
    out[path] = [response.status, JSON.parse(JSON.stringify(response.json, (key, value) => (dropped.includes(key) ? undefined : value)))];
  }
  return out;
}
const names = (seen) => seen["/catalog"][1].sources.map((source) => source.name).sort().join(", ");
const both = async (options) => ({ yigit: await view(state.yigitTv, options), zumra: await view(state.zumraTv, options) });

async function fill(tree) {
  const bootstrapToken = randomBytes(24).toString("base64url");
  must(shim, ["secret", "put", "BOOTSTRAP_TOKEN"], { cwd: join(tree, "server"), env: cloudEnv(), input: bootstrapToken });
  const setUp = () => call("POST", "/setup", { body: { bootstrapToken, username: "yigit", displayName: "Yiğit", password: setupOf(state.passwords.yigit) } });
  let first = await setUp();
  // 503: this machine of Cloudflare's does not have the secret yet.
  for (let i = 0; cloudflare && first.status === 503 && i < 30; i++) {
    await pause(4);
    first = await setUp();
  }
  want("the first account", first, 201);
  if (cloudflare) await pause(15);
  state.yigitTv = want("Yiğit's device signs in", await login("yigit", "android", { name: "Demo TV", platform: "android-tv", appVersion: "0.2.0" }), 200).token;
  const zumra = want("Zümra's account", await call("POST", "/admin/users", { token: state.yigitTv, body: { username: "zumra", displayName: "Zümra", role: "user" } }), 201);
  state.zumraId = zumra.user.id;
  state.yigitId = (await call("GET", "/me", { token: state.yigitTv })).json.user.id;
  want("Zümra's password", await call("POST", "/auth/accept-invite", { body: { code: zumra.invite.code, password: setupOf(state.passwords.zumra) } }), 200);
  state.zumraTv = (await pairTv("Demo Stick")).token;
  for (const body of [
    { name: "Demo liste", kind: "m3u", m3u: { url: "https://lists.example.com/demo.m3u8?key=demo-key" } },
    { name: "Demo sağlayıcı", kind: "xtream", xtream: { server: "http://provider.example.com:8080", username: "demo-user", password: "demo-pass" } },
    { name: "Kapalı liste", kind: "m3u", m3u: { url: "https://lists.example.com/off.m3u8" }, enabled: false },
    { name: "Yalnız Zümra", kind: "m3u", m3u: { url: "https://lists.example.com/zumra.m3u8" }, accessUserIds: [state.zumraId] },
  ]) {
    state.sources.push(want(`shared source ${body.name}`, await call("POST", "/admin/sources", { token: state.yigitTv, body }), 201).source.id);
  }
  for (const [who, token] of [["Yiğit", state.yigitTv], ["Zümra", state.zumraTv]]) {
    const create = { token, headers: { "If-None-Match": "*" } };
    want(`${who}'s settings`, await call("PUT", "/me/settings", { ...create, body: { doc: { schema: 1, last: `demo-${who}` } } }), 200);
    want(`${who}'s channel order`, await call("PUT", `/me/lineups/${state.sources[0]}`, { ...create, body: { doc: { schema: 1, order: [3, 1, 2], who } } }), 200);
    // Once somebody has renumbered a long list the app keeps a number for every channel: a row longer than D1 takes in one statement.
    const numbers = Object.fromEntries(Array.from({ length: 5000 }, (_, i) => [`${who}-${i}-0123456789abcdef`, i + 1]));
    want(`${who}'s 5,000 channel numbers`, await call("PUT", `/me/lineups/${state.sources[1]}`, { ...create, body: { doc: { schema: 1, numbers } } }), 200);
    want(`${who}'s history`, await call("POST", "/me/history", { token, body: { entries: [{ sourceId: state.sources[0], channelKey: "k1", channelName: "Demo 1", startedAt: Date.now() - 60000, watchedSeconds: 30 }] } }), 204);
  }
  state.webCookie = cookieOf(await login("yigit", "web", browser));
}

/** The rows of every table of `columns`' database, those columns only. */
const rowsOf = (asked, columns) =>
  Object.fromEntries(asked(Object.entries(columns).map(([table, names]) => `SELECT ${names.join(", ")} FROM "${table}" ORDER BY rowid`)).map((rows, i) => [Object.keys(columns)[i], rows]));
const columnsOf = (asked) => {
  const tables = contents(asked).tables;
  const wanted = [...tables.keys()].filter((name) => !["sqlite_sequence", "d1_migrations", "rate_limits"].includes(name));
  return Object.fromEntries(asked(wanted.map((table) => `PRAGMA table_info("${table}")`)).map((rows, i) => [wanted[i], rows.map((row) => `"${row.name}"`)]));
};

/** What the new version adds, and what it must keep. */
async function useNewVersion(before) {
  const now = await both();
  same("Yiğit's installed app gets exactly what it got before", before.yigit, now.yigit);
  same("Zümra's TV gets exactly what it got before", before.zumra, now.zumra);
  want("the administrator's open page stays signed in", await call("GET", "/me", { cookie: state.webCookie }), 200);
  const zumraWeb = cookieOf(await login("zumra", "web", browser));
  want("Zümra signs in on the web and gets no administration", await call("GET", "/admin/users", { cookie: zumraWeb }), 403);
  want("nor the administrator's sources", await call("GET", `/admin/users/${state.yigitId}/sources`, { cookie: zumraWeb }), 403);

  const listed = want("the sources from before ownership are listed", await call("GET", "/admin/sources", { cookie: state.webCookie }), 200);
  check("all four, none of them owned", listed.sources.length === 4 && listed.owned.every((owner) => owner.total === 0), listed);
  const give = (id, ownerId) => call("POST", `/admin/sources/${id}/owner`, { cookie: state.webCookie, body: { ownerId } });
  want("the shared list is not given away while Yiğit has nothing else", await give(state.sources[0], state.zumraId), 409);
  want("Yiğit adds a source of their own", await call("POST", "/me/sources", { cookie: state.webCookie, body: { name: "Yiğit'in listesi", kind: "m3u", m3u: { url: "https://own.example.com/yigit.m3u8" } } }), 201);
  for (const id of state.sources) want("an old source goes to Zümra", await give(id, state.zumraId), 200);
  const after = await both();
  check("Zümra's TV keeps its three sources", names(after.zumra) === names(now.zumra), names(after.zumra));
  check("Yiğit's device has only its own", names(after.yigit) === "Yiğit'in listesi", names(after.yigit));
  want("the administrator opens Zümra's account", await call("GET", `/admin/users/${state.zumraId}/sources`, { cookie: state.webCookie }), 200);

  const code = want("Zümra's TV shows a friend code", await call("POST", "/friends/code", { token: state.zumraTv }), 201);
  want("Yiğit types it", await call("POST", "/friends/requests", { cookie: state.webCookie, body: { code: code.code } }), 201);
  want("Zümra accepts", await call("POST", `/friends/${state.yigitId}/accept`, { token: state.zumraTv }), 204);
  await watchTogether();
}

/** The Durable Objects at work, which the new version's deploy adds: a phone's page and a TV in one room. */
async function watchTogether() {
  const sockets = `${address().replace(/^http/, "ws")}/api/v1`;
  const tv = { headers: { Authorization: `Bearer ${state.zumraTv}` } };
  const inbox = await listen(`${sockets}/me/live`, tv);
  check("Zümra's TV waits for word of an invitation", (await inbox.next("hello")) !== null);
  const { room } = want("Yiğit opens a room", await call("POST", "/rooms", { cookie: state.webCookie, body: { name: "Demo oda", controlMode: "members" } }), 201);
  want("invites Zümra", await call("POST", `/rooms/${room.id}/invites`, { cookie: state.webCookie, body: { userId: state.zumraId } }), 201);
  check("the TV gets word of it at once", (await inbox.next("changed")) !== null);
  inbox.end();
  want("Zümra's TV joins", await call("POST", `/rooms/${room.id}/join`, { token: state.zumraTv }), 200);

  const { ticket } = want("Yiğit's page gets a ticket", await call("POST", `/rooms/${room.id}/live-ticket`, { cookie: state.webCookie }), 201);
  const phone = await listen(`${sockets}/rooms/${room.id}/live`, { headers: { Origin: address() }, protocols: ["zumros.room.v1", ticket] });
  const screen = await listen(`${sockets}/rooms/${room.id}/live`, tv);
  check("both are in the room", (await phone.next("hello"))?.you === state.yigitId && (await screen.next("hello"))?.you === state.zumraId);
  phone.say({ type: "chat", text: "Demo mesaj", clientMsgId: "demo-1" });
  check("a message from the phone reaches the TV", (await screen.next("chat"))?.text === "Demo mesaj");
  screen.say({ type: "channel", name: "Demo 1", tvgId: "demo.1" });
  check("the TV's channel reaches the phone", (await phone.next("channel"))?.channel.name === "Demo 1");
  want("the room is closed again", await call("POST", `/rooms/${room.id}/close`, { cookie: state.webCookie }), 204);
  check("and both are told so", (await phone.closed()) === 4409 && (await screen.closed()) === 4409);
}

function wayBack() {
  const back = checkout("back", "HEAD");
  must(join(back, "tools/rehearsal/way-back.sh"), [live], { cwd: back });
  return ready(back);
}
const checkouts = () => ({ old: ready(checkout("old", live)), next: ready(checkout("next", "HEAD")), ...(only === "restore" ? {} : { back: wayBack() }) });

/** Whether anything that follows could reach the live project. Found out without asking the account. */
function independence(trees) {
  start("apart");
  say(`     ${new Date(started).toISOString().slice(0, 16)}Z, from ${live.slice(0, 7)}, which is live, to ${git("rev-parse", "HEAD").slice(0, 7)}`);
  const own = /^name = "(.+)"$/m.exec(readFileSync(join(trees.next, "server/wrangler.toml"), "utf8"))[1];
  // Cloudflare's build deploys to its own project's Worker, whatever name the file holds.
  const worker = process.env.WRANGLER_CI_OVERRIDE_NAME ?? own;
  need("what is deployed from here goes to the rehearsal's own Worker", worker === trial, "Bu derleme provanın projesine ait değil.", worker);
  const strange = Object.values(trees).flatMap((tree) => foreign(join(tree, "server"), liveName, trial));
  need("every version it deploys names the rehearsal's Worker and database and nothing else: no id, route or domain", strange.length === 0, "Ayarlarda provanın olmayan bir ad var.", strange);
  const lock = tryLock(shim, join(work, "lock"), { live: liveName, trial, toml: settings, env: cloudEnv() });
  need(`${lock.tried} commands about the live Worker, the live database, its copies and a domain are refused, none reaches wrangler`, lock.past.length + lock.reached.length === 0, "Canlıyı koruyan kilit çalışmıyor.", lock);
  need("the same lock lets a command about the rehearsal's own through", lock.own, "Kilit provanın kendi komutunu da geri çeviriyor.");
}

/** The version that is live now, set up by its own deploy script and used by two accounts. */
async function today({ old }) {
  start("today");
  await deployed("the live version's own deploy script sets it up", old);
  await fill(old);
  const before = await both();
  check("Yiğit has 2 sources, Zümra 3", before.yigit["/catalog"][1].sources.length === 2 && before.zumra["/catalog"][1].sources.length === 3);
  return before;
}

async function goingBack({ old, next, back }) {
  const quiet = { cwd: join(back, "server"), env: { ...process.env, WRANGLER_SEND_METRICS: "false" } };
  const ownTests = cloudflare ? null : alongside("npx", ["vitest", "run", "--reporter=dot"], quiet);
  const bundled = alongside(join(repo, "server/node_modules/.bin/wrangler"), ["deploy", "--dry-run", "--outdir", join(work, "bundle")], quiet);
  const asked = ask(next, configured(next));

  const before = await today({ old });
  const columns = columnsOf(asked);
  const held = contents(asked);
  const rows = rowsOf(asked, columns);

  start("half");
  const cut = await deploy(next, { ZUMROS_CLOUD_CUTS_LOADS: "1" });
  check("the deploy stops", cut.status === 1 && /is not the same as|d1 execute \S+-backup-\S+ failed/.test(cut.output), cut.output.slice(-400));
  const [unfinished] = backups();
  check("the live database is untouched", differences(held, contents(asked)).length === 0, differences(held, contents(asked)));
  same("the live version still answers", before.yigit, await view(state.yigitTv));

  start("copy");
  const failed = await deploy(next, { ZUMROS_CLOUD_REFUSES: "deploy" });
  check("the new code does not go live", failed.status === 1 && /wrangler deploy failed/.test(failed.output), failed.output.slice(-400));
  check("the unfinished copy is named as one", failed.output.includes(`${unfinished} (not finished; it can be deleted)`), failed.output.slice(-400));
  drop(next, [unfinished]);
  const [first] = backups();
  check("the new copy holds every row and index from before", differences(held, contents(ask(next, first))).length === 0, first);

  start("migrations");
  const migrated = contents(asked);
  const lost = held.schema.filter(({ of }) => !migrated.schema.some((object) => object.of === of));
  check("no table or index from before is gone", lost.length === 0, lost);
  same("every row from before is unchanged in every column it had", rows, rowsOf(asked, columns));
  const [broken, [{ quick_check: quick }]] = asked(["PRAGMA foreign_key_check", "PRAGMA quick_check"]);
  check("no dangling reference, integrity ok", broken.length === 0 && quick === "ok", [broken, quick]);
  same("the live version on the new tables: Yiğit gets exactly the same", before.yigit, await view(state.yigitTv));
  same("the live version on the new tables: Zümra gets exactly the same", before.zumra, await view(state.zumraTv));
  const made = want("it still adds a source", await call("POST", "/admin/sources", { token: state.yigitTv, body: { name: "Arada eklenen", kind: "m3u", m3u: { url: "https://lists.example.com/between.m3u8" } } }), 201);
  want("and deletes it", await call("DELETE", `/admin/sources/${made.source.id}`, { token: state.yigitTv }), 204);
  const between = await both();

  start("update");
  const second = await deployed("the build run again deploys it", next);
  check("after a second copy, of the data as it is by then", backups().length === 2 && !/not finished/.test(second.output), backups());
  await useNewVersion(between);
  const used = await both();

  start("back");
  if (ownTests === null) {
    skip("Eski sürümün kendi testleri", "Cloudflare hakkında bir şey göstermez; GitHub'da her gönderimde çalışıyor");
  } else {
    const tests = await ownTests;
    const count = /Tests\s+(\d+) passed \((\d+)\)/.exec(tests.output.replace(/\u001b\[\d+m/g, ""));
    check(`the old version's own tests pass in the way back: ${count?.[1] ?? "?"} of ${count?.[2] ?? "?"}`, tests.status === 0 && count?.[1] === count?.[2], tests.output.slice(-600));
  }
  const dry = await bundled;
  check("wrangler accepts its bundle, with the classes Cloudflare insists on", dry.status === 0 && /ROOMS/.test(dry.output) && /INBOX/.test(dry.output), dry.output.slice(-600));
  await deployed("the old code is deployed after a copy of the present data", back, { also: () => backups().length === 3 });
  const zumraBack = await view(state.zumraTv);
  const yigitBack = await view(state.yigitTv);
  check("Zümra's TV keeps its three sources", names(zumraBack) === names(used.zumra), names(zumraBack));
  same("and the addresses in them", { a: used.zumra["/catalog"][1].sources }, { a: zumraBack["/catalog"][1].sources });
  check("Yiğit's device has its own and no other", names(yigitBack) === "Yiğit'in listesi", names(yigitBack));
  same("settings, devices and history are the same", { a: used.zumra["/me/settings"], b: used.zumra["/me/devices"], c: used.zumra["/me/history?limit=50"] }, { a: zumraBack["/me/settings"], b: zumraBack["/me/devices"], c: zumraBack["/me/history?limit=50"] });
  want("Watch Party is not there", await call("GET", "/rooms", { token: state.zumraTv }), 404);
  want("a TV that asks for word of an invitation is told there is none", await call("GET", "/me/live", { token: state.zumraTv }), 404);
  const pairedBack = await pairTv("Demo Stick 2");
  want("and signed out again in the panel", await call("POST", `/admin/devices/${pairedBack.session.device.id}/revoke`, { token: state.yigitTv }), 204);

  start("forward");
  await deployed("the new version is deployed again", next);
  const forward = await both();
  check("the sources are where they were", names(forward.zumra) === names(used.zumra) && names(forward.yigit) === names(used.yigit), [names(forward.zumra), names(forward.yigit)]);
  await watchTogether();
  return before;
}

async function inOneGo(trees) {
  const before = await today(trees);
  start("update");
  await deployed("it is deployed after a copy", trees.next, { also: () => backups().length === 1 });
  await useNewVersion(before);
  return before;
}

/** The database a restore made, beside the copy it was made from. Before anybody uses it. */
function compare(tree, copy, migrations) {
  const found = beside(ask(tree, copy), ask(tree, configured(tree)), migrations);
  say(`     ${configured(tree)} beside its copy ${copy}:`);
  for (const { text } of found.lines) say(`       ${text}`);
  compared.push(`${copy}: ${found.summary}`);
  check("table by table the same as its copy, but for what a restore changes on purpose", found.same, found.lines.filter((line) => !line.same));
}

/** On a database that `before` was seen in, whose oldest copy is from before the migrations. */
async function restoring({ old, next }, before) {
  const asked = ask(next, configured(next));
  const [first] = backups();

  start("accident");
  // The minute the copy is made, and what happens after it.
  const known = await both({ revisions: false });
  await deployed("a copy on request", next, { extra: { ZUMROS_BACKUP: "1" } });
  const newest = backups().at(-1);
  const kept = contents(ask(next, newest));
  const lostTv = await pairTv("Demo Stick 3");
  const etag = (await call("GET", "/catalog", { token: state.zumraTv })).headers.etag;
  const yigitDevices = (await call("GET", "/me/devices", { token: state.yigitTv })).json.devices;
  const web = yigitDevices.find((device) => device.platform === "web" && device.revokedAt === null);
  want("a device is signed out after the copy", await call("POST", `/admin/devices/${web.id}/revoke`, { token: state.yigitTv }), 204);
  asked(["DELETE FROM source_access", "DELETE FROM sources", "DROP TABLE documents"]);
  const hurt = await both();
  check("the accident: no source and no channel order is left", hurt.zumra["/catalog"][1].sources.length === 0 && hurt.zumra["/me/settings"][0] === 500, [hurt.zumra["/catalog"], hurt.zumra["/me/settings"]]);
  const accident = contents(asked);

  must(process.execPath, ["scripts/restore.mjs", newest], { cwd: join(next, "server"), env: cloudEnv() });
  const into = configured(next);
  await deployed("the restore is deployed", next);
  compare(next, newest, 0);
  const healed = await both({ revisions: false });
  const withoutDevices = ({ "/me/devices": _, ...rest }) => rest;
  same("Zümra's TV has everything back, without signing in", withoutDevices(known.zumra), withoutDevices(healed.zumra));
  same("so has Yiğit's device", withoutDevices(known.yigit), withoutDevices(healed.yigit));
  want("what was signed out after the copy stays signed out", await call("GET", "/me", { cookie: state.webCookie }), 401);
  want("a TV paired after the copy has to be paired again", await call("GET", "/me", { token: lostTv.token }), 401);
  want("a TV that knows a later list than the copy's gets the list, not \"unchanged\"", await call("GET", "/catalog", { token: state.zumraTv, headers: { "If-None-Match": etag } }), 200);
  check("the damaged database is as the accident left it", differences(accident, contents(asked)).length === 0);
  check("the copy is as it was", differences(kept, contents(ask(next, newest))).length === 0);
  await deployed("another deploy restores nothing again", next, { also: (output) => !/Restored/.test(output) && configured(next) === into });

  start("gone");
  drop(next, [into]);
  must("git", ["checkout", "--quiet", "--", "server/wrangler.toml"], { cwd: next });
  rename(next);
  must(process.execPath, ["scripts/restore.mjs", first], { cwd: join(next, "server"), env: cloudEnv() });
  await deployed("it is restored and migrated for the new version", next, { also: (output) => /Tried on the copy/.test(output) });
  const migrations = (tree) => readdirSync(join(tree, "server/migrations")).length;
  compare(next, first, migrations(next) - migrations(old));
  const firstDay = await both();
  const plain = ({ "/me/devices": _, "/catalog": catalog, ...rest }) => ({ ...rest, sources: catalog[1].sources });
  const unversioned = (seen) => JSON.parse(JSON.stringify(plain(seen), (key, value) => (["rev", "updatedAt"].includes(key) ? undefined : value)));
  same("Zümra's TV has what it had on the first day", unversioned(before.zumra), unversioned(firstDay.zumra));
  same("so has Yiğit's device", unversioned(before.yigit), unversioned(firstDay.yigit));
  if (only === "cloudflare") check(`never more than ${MOST} databases at a time`, mostDatabases <= MOST, mostDatabases);
  if (!cloudflare) skip("Zamanda geri alma (Time Travel)", "yalnız gerçek Cloudflare'da var");
}

/** What can only be tried on Cloudflare: its own way back in time, on the rehearsal's database. */
async function timeTravel({ next }) {
  start("time");
  const name = configured(next);
  const seen = await both();
  const held = contents(ask(next, name));
  const { bookmark } = JSON.parse(account(next, "d1", "time-travel", "info", name, "--json"));
  ask(next, name)(["DELETE FROM audit", "DELETE FROM source_access"]);
  check("rows are gone", differences(held, contents(ask(next, name))).length > 0);
  account(next, "d1", "time-travel", "restore", name, `--bookmark=${bookmark}`, "--json");
  const found = differences(held, contents(ask(next, name)));
  check("the bookmark brings them back", found.length === 0, found);
  same("and Zümra's TV gets its sources from it", seen.zumra["/catalog"][1].sources, (await both()).zumra["/catalog"][1].sources);
}

/** Everything on one Worker, one after the other. What is there at the end stays there. */
async function onCloudflare(trees) {
  independence(trees);
  const others = Number(account(trees.next, "room"));
  const earlier = databases();
  const keys = cloudflare ? keysOf(trees.next) : [];
  need("there is no database of an earlier rehearsal", earlier.length === 0, `Önceki provadan ${earlier.length} veritabanı duruyor.`);
  need("the rehearsal's Worker holds no key", keys.length === 0, "Worker önceki provadan kalma; önce boşaltılmalı.");
  need(`the account holds ${others} other databases, and there is room for ${MOST} more`, others + MOST <= ROOM, `Hesapta ${others} veritabanı var; prova ${MOST} yer daha ister, ücretsiz planda sınır ${ROOM}.`);
  const before = await goingBack(trees);
  const superseded = backups().slice(1);
  drop(trees.next, superseded);
  say(`     Deleted on the way, copies the rehearsal made and no longer needs: ${superseded.join(", ")}`);
  await restoring(trees, before);
  if (cloudflare) await timeTravel(trees);
  start("rest");
  check(`the account still holds ${others} other databases`, Number(account(trees.next, "room")) - databases().length === others);
  check("no command was about another name than the rehearsal's own", elsewhere().length === 0, elsewhere());
}

/** The names of the Worker's secrets. */
function keysOf(tree, ...config) {
  try {
    return JSON.parse(account(tree, "secret", "list", "--format", "json", ...config)).map((secret) => secret.name);
  } catch (error) {
    // A project that nothing was deployed to yet may have no Worker.
    if (/not found|does not exist/.test(error.message)) return [];
    throw error;
  }
}

/** Makes the Worker as good as new: without code, database, Durable Objects and keys. */
function emptied(tree) {
  const config = ["--config", "wrangler.empty.toml"];
  const classes = [["v1", "new_sqlite_classes"], ["emptied", "deleted_classes"]].map(([tag, kind]) => `[[migrations]]\ntag = "${tag}"\n${kind} = ["RoomObject", "InboxObject"]\n`);
  writeFileSync(join(tree, "server/empty.mjs"), 'export default { fetch: () => new Response("empty") };\n');
  // One that never came as far as the new version has no Durable Object classes to delete.
  for (const migrations of [classes.join(""), ""]) {
    writeFileSync(join(tree, "server/wrangler.empty.toml"), `name = "${trial}"\nmain = "empty.mjs"\ncompatibility_date = "2026-12-01"\n${migrations}`);
    const { status, output } = run(shim, ["deploy", ...config], { cwd: join(tree, "server"), env: cloudEnv() });
    if (status !== 0) {
      say(output.trim());
      continue;
    }
    for (const key of keysOf(tree, ...config)) account(tree, "secret", "delete", key, ...config);
    return true;
  }
  return false;
}

/** Removes what rehearsals left on Cloudflare, once the owner has agreed. The project itself is theirs to delete. */
function clearAway({ next }) {
  const empty = emptied(next);
  say(empty ? `${trial} adlı Worker boşaltıldı: kodu, odaları ve anahtarları silindi.` : `${trial} adlı Worker boşaltılamadı.`);
  const own = databases();
  say(own.length === 0 ? "Provadan kalan veritabanı yok." : `Provanın silinen veritabanları (${own.length}):`);
  for (const name of own) {
    drop(next, [name]);
    say(`  - ${name}`);
  }
  const rest = databases();
  if (rest.length > 0) throw new Stopped(`Silinemeyen: ${rest.join(", ")}`);
  if (!empty) throw new Stopped("Yeni bir prova için proje Cloudflare panelinden silinip yeniden kurulmalı.");
  say(`Kalan: yalnız ${trial} adlı boş proje; o, Cloudflare panelinden silinir.`);
}

/**
 * Puts the log at the rehearsal's own address, for whoever reads it on a phone: also of one that
 * ended where the Worker has no database, and, as a page alone, where the Worker itself is refused.
 */
function show(tree, lines) {
  const uuid = inAccount?.find((each) => each.name === configured(tree))?.uuid;
  const own = readFileSync(join(tree, "server/wrangler.toml"), "utf8");
  const whole = uuid ? own.replace(/^database_name = .*$/m, `$&\ndatabase_id = "${uuid}"`) : own.replace(/^\[\[d1_databases\]\][^[]*/m, "");
  const alone = `name = "${trial}"\ncompatibility_date = "2026-12-01"\n[assets]\ndirectory = "../admin/dist"\n`;
  writeFileSync(join(tree, "admin/dist/log.css"), STYLE);
  writeFileSync(join(tree, "admin/dist/index.html"), page(lines));
  let output;
  for (const text of [whole, alone]) {
    writeFileSync(join(tree, "server/wrangler.log.toml"), text);
    const result = run(shim, ["deploy", "--config", "wrangler.log.toml"], { cwd: join(tree, "server"), env: cloudEnv() });
    if (result.status === 0) return;
    output = result.output;
  }
  throw new Error(output.trim().split("\n").at(-1));
}

const rehearsals = {
  "going-back": async (trees) => {
    independence(trees);
    await goingBack(trees);
  },
  restore: async (trees) => restoring(trees, await inOneGo(trees)),
  cloudflare: onCloudflare,
};
const wishes = {
  rehearse: () => rehearsals[only](checkouts()),
  delete: () => clearAway({ next: ready(checkout("next", "HEAD")) }),
  nothing: () => say("Bu gönderimde Cloudflare'da yapılacak bir şey yok."),
};
if (!(wish in wishes)) throw new Error(`on-cloudflare says neither rehearse nor delete nor nothing: ${wish}`);

/** The clone of CI, and of Cloudflare's build, may hold only the newest commit. */
function fetchLive() {
  if (run("git", ["-C", repo, "cat-file", "-e", `${live}^{commit}`]).status === 0) return;
  const from = (place) => run("git", ["-C", repo, "fetch", "--quiet", "--depth", "1", place, live]).status === 0;
  if (!from("origin") && !from("https://github.com/yigitsozbir-alt/zumros-tv.git")) throw new Error(`The live version ${live} cannot be fetched.`);
}
const inShort = (error) => error.message.split("\n")[0].slice(0, 300);

let stopped;
let untouched = false;
let left;
let removed;
async function here() {
  mkdirSync(cloud, { mode: 0o700 });
  try {
    await wishes[wish]();
    end();
  } catch (error) {
    stopped = hidden(`${part ? `${part.name}: ` : ""}${inShort(error)}`);
    untouched = error instanceof Untouched;
    if (!(error instanceof Stopped)) say(error.stack);
    if (existsSync(join(cloud, "worker.log"))) say(readFileSync(join(cloud, "worker.log"), "utf8").slice(-3000));
  }
  if (only !== "cloudflare" || wish !== "rehearse") return;
  try {
    const names = databases();
    left = names.length + deploys === 0 ? [] : [`${trial} adlı Worker`, ...names];
    removed = [...made].filter((name) => !names.includes(name));
  } catch (error) {
    left = [hidden(`listelenemedi: ${inShort(error)}`)];
  }
}
async function sideBySide() {
  const names = ["going-back", "restore"];
  const files = names.map((name) => join(work, `${name}.json`));
  const done = await Promise.all(names.map((name, i) => alongside(process.execPath, [fileURLToPath(import.meta.url), "--only", name, files[i]])));
  for (const [i, name] of names.entries()) {
    console.log(`\n===== ${name} =====\n${done[i].output.trim()}`);
    const its = existsSync(files[i]) ? JSON.parse(readFileSync(files[i], "utf8")) : { stopped: "no results", parts: [], results: [], skipped: [] };
    parts.push(...its.parts);
    results.push(...its.results);
    skipped.push(...its.skipped);
    compared.push(...(its.compared ?? []));
    if (its.stopped !== undefined) stopped = `${name}: ${its.stopped}`;
  }
}

const givenSoFar = () => readFileSync(join(cloud, "commands"), "utf8").trim().split("\n").map((line) => JSON.parse(line));
const namesIn = (given) => [...new Set(given.flatMap((each) => each.names))].sort();
/** The names in the commands so far that are not the rehearsal's own. */
const elsewhere = () => namesIn(givenSoFar()).filter((name) => name !== trial && !name?.startsWith(`${trial}-`));

/** What wrangler was asked for, and by which names: the evidence that nothing else was touched. */
function commands() {
  const given = givenSoFar();
  say(`\nCommands to wrangler: ${given.length}`);
  for (const what of [...new Set(given.map((each) => each.what))].sort()) {
    const own = given.filter((each) => each.what === what);
    say(`     ${what}: ${own.length}, ${Math.round(own.reduce((sum, each) => sum + each.ms, 0) / 1000)} s`);
  }
  say(`     about: ${namesIn(given).join(", ")}`);
  const others = elsewhere();
  const again = given.reduce((sum, each) => sum + (each.again ?? 0), 0);
  return `Verilen komut: ${given.length}, ${others.length === 0 ? `hepsi yalnız ${trial} adlarıyla` : `BAŞKA ADLARLA DA: ${others.join(", ")}`}${again === 0 ? "" : `; cevabı gelmeyip yeniden sorulan soru: ${again}`}`;
}

// Before two rehearsals begin side by side: git lets only one fetch at a time.
if (wish === "rehearse") fetchLive();
await (only ? here() : sideBySide());

const file = cloudflare ? null : process.argv[only ? 4 : 2];
const asked = only === "cloudflare" && existsSync(join(cloud, "commands")) ? commands() : undefined;
const report = { place: cloudflare ? "gerçek Cloudflare, uydurma veri" : "bu makine, Cloudflare taklidi, uydurma veri", parts, results, skipped, stopped, compared, left, removed, asked, seconds: secondsSince(started) };
const good = wish === "rehearse" ? passed(report) : stopped === undefined;
if (file) {
  const failed = results.filter((result) => !result.ok).length;
  writeFileSync(file, `${JSON.stringify({ live, rehearsed: git("rev-parse", "HEAD").trim(), finished: new Date().toISOString(), seconds: report.seconds, stopped, passed: results.length - failed, failed, skipped, compared, parts, results }, null, 2)}\n`);
}
const told = wish === "rehearse" ? summary(report) : stopped === undefined ? [] : [`Durdu: ${stopped}`];
// The page of an earlier rehearsal is not covered by one that did not begin.
if (only === "cloudflare" && wish === "rehearse" && !untouched) {
  try {
    show(join(work, "next"), [...told, "", ...log].map(hidden));
    told.push(`Günlüğün tamamı: ${address()}`);
  } catch (error) {
    told.push(`Günlük sayfası yapılamadı: ${hidden(inShort(error))}`);
  }
}
// One that ran beside another leaves the last word to the two together.
if (!(only && file)) console.log(["", "=".repeat(40), ...told, "=".repeat(40)].join("\n"));

run(shim, ["stop"], { env: cloudEnv() });
for (const tree of ["old", "next", "back"]) if (existsSync(join(work, tree))) git("worktree", "remove", "--force", join(work, tree));
rmSync(work, { recursive: true, force: true });
process.exit(good ? 0 : 1);
