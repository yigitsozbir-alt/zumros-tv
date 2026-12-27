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
// does the same, one after the other, on the Cloudflare account wrangler is signed in to, with a
// Worker and databases of its own (docs/deployment.md, "Rehearsing on Cloudflare").
import { spawn, spawnSync } from "node:child_process";
import { pbkdf2Sync, randomBytes } from "node:crypto";
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from "node:fs";
import { request as http } from "node:http";
import { request as https } from "node:https";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { contents, differences } from "../../server/scripts/copy.mjs";

const repo = fileURLToPath(new URL("../..", import.meta.url));
const live = readFileSync(join(repo, "tools/rehearsal/live-version"), "utf8").trim();
const cloudflare = process.argv[2] === "--cloudflare";
const only = cloudflare ? "cloudflare" : process.argv[2] === "--only" ? process.argv[3] : null;
const work = mkdtempSync(join(tmpdir(), "zumros-rehearsal-"));
const cloud = join(work, "cloud");
const port = { restore: "8795", cloudflare: "8797" }[only] ?? "8796";
const trial = `${/^name = "(.+)"$/m.exec(readFileSync(join(repo, "server/wrangler.toml"), "utf8"))[1]}-prova`;
const shim = join(repo, "tools/rehearsal/wrangler.mjs");

const results = [];
let part = "";
const check = (name, ok, got = "") => {
  results.push({ part, name, ok });
  console.log(`${ok ? "ok  " : "FAIL"} ${name}${ok ? "" : `  -> ${JSON.stringify(got)?.slice(0, 600)}`}`);
};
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
  const live = trial.replace(/-prova$/, "");
  for (const [file, named] of [["server/wrangler.toml", /^((?:database_)?name = )"(.+)"$/gm], ["server/scripts/deploy.mjs", /("apply", )"(.+)"(?=, "--remote")/g]]) {
    const text = readFileSync(join(tree, file), "utf8");
    writeFileSync(join(tree, file), text.replace(named, (all, before, name) => (name === live ? `${before}"${trial}"` : all)));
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
let mostDatabases = 0;
/** What Cloudflare's build runs after a merge. */
async function deploy(tree, extra) {
  const result = run(process.execPath, ["scripts/deploy.mjs"], { cwd: join(tree, "server"), env: cloudEnv(extra) });
  if (cloudflare && result.status === 0) await everywhere();
  if (only === "cloudflare") mostDatabases = Math.max(mostDatabases, databases().length);
  console.log(result.output.split("\n").filter((line) => /copy|copies|Copy|Restored|stopping|Tried|not deployed/.test(line)).map((line) => `     ${line}`).join("\n"));
  return result;
}
/** Cloudflare needs a moment until every machine runs a new version, and longer for a new address. */
async function everywhere() {
  for (let i = 0; i < 60 && (await call("GET", "/health").catch(() => null))?.status !== 200; i++) await pause(5);
  await pause(15);
}
const account = (tree, ...args) => must(shim, args, { cwd: join(tree, "server"), env: cloudEnv() });
const databases = () => JSON.parse(account(join(work, "next"), "d1", "list", "--json")).map((database) => database.name);
const backups = () => databases().filter((name) => /-backup-/.test(name)).sort();
const address = () => readFileSync(join(cloud, "address"), "utf8");
const configured = (tree) => /^database_name = "(.+)"$/m.exec(readFileSync(join(tree, "server/wrangler.toml"), "utf8"))[1];
const ask = (tree, name) => (statements) =>
  JSON.parse(account(tree, "d1", "execute", name, "--remote", "--json", "--command", statements.join("; "))).map((answer) => answer.results);

/** Each request has its own connection: the Worker is replaced between them. */
function call(method, path, { body, token, cookie, headers = {} } = {}) {
  const text = body === undefined ? "" : JSON.stringify(body);
  const server = address();
  return new Promise((resolve, reject) => {
    const sent = (server.startsWith("https") ? https : http)(`${server}/api/v1${path}`, {
      method,
      agent: false,
      headers: {
        ...(body === undefined ? {} : { "Content-Type": "application/json", "Content-Length": Buffer.byteLength(text) }),
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        ...(cookie ? { Cookie: cookie, "X-Zumros-Csrf": "1", Origin: server } : {}),
        ...headers,
      },
    });
    sent.on("error", reject);
    sent.on("response", (response) => {
      let answer = "";
      response.setEncoding("utf8").on("data", (piece) => (answer += piece)).on("error", reject);
      response.on("end", () => resolve({ status: response.statusCode, json: answer ? JSON.parse(answer) : null, headers: response.headers }));
    });
    sent.end(text);
  });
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
  if (cloudflare) await everywhere();
  want("the first account", await call("POST", "/setup", { body: { bootstrapToken, username: "yigit", displayName: "Yiğit", password: setupOf(state.passwords.yigit) } }), 201);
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

async function watchTogether() {
  const { room } = want("Yiğit opens a room", await call("POST", "/rooms", { cookie: state.webCookie, body: { name: "Demo oda", controlMode: "members" } }), 201);
  want("invites Zümra", await call("POST", `/rooms/${room.id}/invites`, { cookie: state.webCookie, body: { userId: state.zumraId } }), 201);
  want("Zümra's TV joins", await call("POST", `/rooms/${room.id}/join`, { token: state.zumraTv }), 200);
  want("the room is closed again", await call("POST", `/rooms/${room.id}/close`, { cookie: state.webCookie }), 204);
}

function start(name) {
  part = name;
  console.log(`\n${part}`);
}

const checkouts = () => ({ old: ready(checkout("old", live)), next: ready(checkout("next", "HEAD")) });

/** The version that is live now, set up by its own deploy script and used by two accounts. */
async function today({ old }) {
  start(`Today's version (${live.slice(0, 7)}), with data`);
  check("the live version's own deploy script sets it up", (await deploy(old)).status === 0);
  await fill(old);
  const before = await both();
  check("Yiğit has 2 sources, Zümra 3", before.yigit["/catalog"][1].sources.length === 2 && before.zumra["/catalog"][1].sources.length === 3);
  return before;
}

async function goingBack({ old, next }) {
  const back = checkout("back", "HEAD");
  must(join(back, "tools/rehearsal/way-back.sh"), [live], { cwd: back });
  ready(back);
  const quiet = { cwd: join(back, "server"), env: { ...process.env, WRANGLER_SEND_METRICS: "false" } };
  const ownTests = alongside("npx", ["vitest", "run", "--reporter=dot"], quiet);
  const bundled = alongside(join(repo, "server/node_modules/.bin/wrangler"), ["deploy", "--dry-run", "--outdir", join(work, "bundle")], quiet);
  const asked = ask(next, configured(next));

  const before = await today({ old });
  const columns = columnsOf(asked);
  const held = contents(asked);
  const rows = rowsOf(asked, columns);

  start("A copy that is not whole");
  const cut = await deploy(next, { ZUMROS_CLOUD_CUTS_LOADS: "1" });
  check("the deploy stops", cut.status === 1 && /is not the same as|d1 execute \S+-backup-\S+ failed/.test(cut.output), cut.output.slice(-400));
  const [unfinished] = backups();
  check("the live database is untouched", differences(held, contents(asked)).length === 0, differences(held, contents(asked)));
  same("the live version still answers", before.yigit, await view(state.yigitTv));

  start("Copy and migrations, with a deploy that then fails");
  const failed = await deploy(next, { ZUMROS_CLOUD_REFUSES: "deploy" });
  check("the new code does not go live", failed.status === 1 && /wrangler deploy failed/.test(failed.output), failed.output.slice(-400));
  check("the unfinished copy is named as one", failed.output.includes(`${unfinished} (not finished; it can be deleted)`), failed.output.slice(-400));
  account(next, "d1", "delete", unfinished, "-y");
  const [first] = backups();
  check("the new copy holds every row and index from before", differences(held, contents(ask(next, first))).length === 0, first);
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

  start("The new version");
  const second = await deploy(next);
  check("the build run again deploys it", second.status === 0, second.output.slice(-400));
  check("after a second copy, of the data as it is by then", backups().length === 2 && !/not finished/.test(second.output), backups());
  await useNewVersion(between);
  const used = await both();

  start("Back to the old code, on the data the new version left");
  const tests = await ownTests;
  const passed = /Tests\s+(\d+) passed \((\d+)\)/.exec(tests.output.replace(/\u001b\[\d+m/g, ""));
  check(`the old version's own tests pass in the way back: ${passed?.[1] ?? "?"} of ${passed?.[2] ?? "?"}`, tests.status === 0 && passed?.[1] === passed?.[2], tests.output.slice(-600));
  const dry = await bundled;
  check("wrangler accepts its bundle, with the classes Cloudflare insists on", dry.status === 0 && /ROOMS/.test(dry.output) && /INBOX/.test(dry.output), dry.output.slice(-600));
  const wentBack = await deploy(back);
  check("the old code is deployed after a copy of the present data", wentBack.status === 0 && backups().length === 3, wentBack.output.slice(-400));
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

  start("Forward again");
  check("the new version is deployed again", (await deploy(next)).status === 0);
  const forward = await both();
  check("the sources are where they were", names(forward.zumra) === names(used.zumra) && names(forward.yigit) === names(used.yigit), [names(forward.zumra), names(forward.yigit)]);
  await watchTogether();
  return before;
}

async function inOneGo(trees) {
  const before = await today(trees);
  start("The new version, deployed in one go");
  check("it is deployed after a copy", (await deploy(trees.next)).status === 0 && backups().length === 1);
  await useNewVersion(before);
  return before;
}

/** On a database that `before` was seen in, whose oldest copy is from before the migrations. */
async function restoring({ next }, before) {
  const asked = ask(next, configured(next));
  const [first] = backups();

  start("An accident, and the restore");
  // The minute the copy is made, and what happens after it.
  const known = await both({ revisions: false });
  check("a copy on request", (await deploy(next, { ZUMROS_BACKUP: "1" })).status === 0);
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
  const restored = await deploy(next);
  check("the restore is deployed", restored.status === 0, restored.output.slice(-600));
  const healed = await both({ revisions: false });
  const withoutDevices = ({ "/me/devices": _, ...rest }) => rest;
  same("Zümra's TV has everything back, without signing in", withoutDevices(known.zumra), withoutDevices(healed.zumra));
  same("so has Yiğit's device", withoutDevices(known.yigit), withoutDevices(healed.yigit));
  want("what was signed out after the copy stays signed out", await call("GET", "/me", { cookie: state.webCookie }), 401);
  want("a TV paired after the copy has to be paired again", await call("GET", "/me", { token: lostTv.token }), 401);
  want("a TV that knows a later list than the copy's gets the list, not \"unchanged\"", await call("GET", "/catalog", { token: state.zumraTv, headers: { "If-None-Match": etag } }), 200);
  check("the damaged database is as the accident left it", differences(accident, contents(asked)).length === 0);
  check("the copy is as it was", differences(kept, contents(ask(next, newest))).length === 0);
  const again = await deploy(next);
  check("another deploy restores nothing again", again.status === 0 && !/Restored/.test(again.output) && configured(next) === into, again.output.slice(-400));

  start("The live database itself is gone; the oldest copy, from before the migrations");
  account(next, "d1", "delete", into, "-y");
  must("git", ["checkout", "--quiet", "--", "server/wrangler.toml"], { cwd: next });
  rename(next);
  must(process.execPath, ["scripts/restore.mjs", first], { cwd: join(next, "server"), env: cloudEnv() });
  const oldest = await deploy(next);
  check("it is restored and migrated for the new version", oldest.status === 0 && /Tried on the copy/.test(oldest.output), oldest.output.slice(-600));
  const firstDay = await both();
  const plain = ({ "/me/devices": _, "/catalog": catalog, ...rest }) => ({ ...rest, sources: catalog[1].sources });
  const unversioned = (seen) => JSON.parse(JSON.stringify(plain(seen), (key, value) => (["rev", "updatedAt"].includes(key) ? undefined : value)));
  same("Zümra's TV has what it had on the first day", unversioned(before.zumra), unversioned(firstDay.zumra));
  same("so has Yiğit's device", unversioned(before.yigit), unversioned(firstDay.yigit));
}

/** What can only be tried on Cloudflare: its own way back in time, on the rehearsal's database. */
async function timeTravel({ next }) {
  start("Time Travel");
  const name = configured(next);
  const held = contents(ask(next, name));
  const { bookmark } = JSON.parse(account(next, "d1", "time-travel", "info", name, "--json"));
  ask(next, name)(["DELETE FROM audit", "DELETE FROM source_access"]);
  check("rows are gone", differences(held, contents(ask(next, name))).length > 0);
  account(next, "d1", "time-travel", "restore", name, `--bookmark=${bookmark}`, "--json");
  const found = differences(held, contents(ask(next, name)));
  check("the bookmark brings them back", found.length === 0, found);
}

/** Everything on one Worker, and none of its databases left at the end: an account has room for ten. */
async function onCloudflare(trees) {
  const drop = (names) => names.forEach((name) => account(trees.next, "d1", "delete", name, "-y"));
  drop(databases());
  try {
    const before = await goingBack(trees);
    drop(backups().slice(1));
    await restoring(trees, before);
    if (cloudflare) await timeTravel(trees);
    check(`room for ${mostDatabases} databases was enough`, mostDatabases <= 6, mostDatabases);
  } finally {
    drop(databases());
  }
  check("none of its databases is left", databases().length === 0, databases());
}

const started = Date.now();
// CI's clone holds only the newest commit. Fetched before the two begin: git lets only one do it at a time.
if (run("git", ["-C", repo, "cat-file", "-e", `${live}^{commit}`]).status !== 0) git("fetch", "--quiet", "--depth", "1", "origin", live);
const rehearsals = {
  "going-back": goingBack,
  restore: async (trees) => restoring(trees, await inOneGo(trees)),
};
let ended = true;
if (only) {
  mkdirSync(cloud, { mode: 0o700 });
  try {
    await (only === "cloudflare" ? onCloudflare : rehearsals[only])(checkouts());
  } catch (thrown) {
    ended = false;
    console.error(thrown);
    if (existsSync(join(cloud, "worker.log"))) console.error(readFileSync(join(cloud, "worker.log"), "utf8").slice(-3000));
  }
  run(shim, ["stop"], { env: cloudEnv() });
  for (const tree of ["old", "next", "back"]) if (existsSync(join(work, tree))) git("worktree", "remove", "--force", join(work, tree));
} else {
  const files = Object.keys(rehearsals).map((name) => join(work, `${name}.json`));
  const done = await Promise.all(Object.keys(rehearsals).map((name, i) => alongside(process.execPath, [fileURLToPath(import.meta.url), "--only", name, files[i]])));
  done.forEach(({ output }, i) => {
    console.log(`\n===== ${Object.keys(rehearsals)[i]} =====\n${output.trim()}`);
    const part = existsSync(files[i]) ? JSON.parse(readFileSync(files[i], "utf8")) : { ended: false, results: [] };
    results.push(...part.results);
    ended &&= part.ended;
  });
}
const failed = results.filter((result) => !result.ok).length;
const seconds = Math.round((Date.now() - started) / 1000);
const file = cloudflare ? null : process.argv[only ? 4 : 2];
if (file) {
  writeFileSync(file, `${JSON.stringify({ live, rehearsed: git("rev-parse", "HEAD").trim(), finished: new Date().toISOString(), seconds, ended, passed: results.length - failed, failed, results }, null, 2)}\n`);
}
rmSync(work, { recursive: true, force: true });
console.log(`\n${results.length - failed} ok, ${failed} failed, ${seconds} s${ended ? "" : "; ended early"}`);
process.exit(failed > 0 || !ended ? 1 : 0);
