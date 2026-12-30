// A rehearsal on Cloudflare may touch only what it made itself. Run: node --test tools/rehearsal/guard.test.mjs
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { once } from "node:events";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, test } from "node:test";
import { fileURLToPath } from "node:url";

const shim = fileURLToPath(new URL("./wrangler.mjs", import.meta.url));
const config = readFileSync(new URL("../../server/wrangler.toml", import.meta.url), "utf8");
const live = /^database_name = "(.+)"$/m.exec(config)[1];
const trial = `${live}-prova`;
const folder = mkdtempSync(join(tmpdir(), "zumros-guard-"));
after(() => rmSync(folder, { recursive: true, force: true }));

/** Without `account` there are no credentials: a command that gets past the guard ends at wrangler's own refusal. */
async function command(args, { name = trial, toml = config, project, account = {} } = {}) {
  writeFileSync(join(folder, "wrangler.toml"), toml);
  const env = { PATH: process.env.PATH, HOME: folder, CI: "1", ZUMROS_CLOUD: folder, ZUMROS_CLOUD_REAL: "1", ZUMROS_CLOUD_NAME: name, ZUMROS_CLOUD_WAITS: "0", ...account };
  if (project !== undefined) env.WRANGLER_CI_OVERRIDE_NAME = project;
  const child = spawn(shim, args, { cwd: folder, env, stdio: ["ignore", "pipe", "pipe"] });
  let output = "";
  for (const stream of [child.stdout, child.stderr]) stream.setEncoding("utf8").on("data", (piece) => (output += piece));
  const [status] = await once(child, "close");
  return { status, output };
}
const REFUSED = /Not the rehearsal's own; refused\./;
const about = (database) => [
  ["d1", "create", database, "--location", "eeur"],
  ["d1", "delete", database, "-y"],
  ["d1", "execute", database, "--remote", "--command", "SELECT 1"],
  ["d1", "export", database, "--remote", "--output", join(folder, "x.sql")],
  ["d1", "migrations", "apply", database, "--remote"],
  ["d1", "time-travel", "restore", database, "--bookmark=x"],
];

const renamed = (worker, database) => config.replace(/^name = ".+"$/m, `name = "${worker}"`).replace(/^database_name = ".+"$/m, `database_name = "${database}"`);

test("every command about the live database, a copy of it, or none is refused", async () => {
  for (const database of [live, `${live}-backup-20261227-071510-45912beb`, `${live}-restored-20261227-071510`, `${trial}x`, ""]) {
    for (const args of about(database)) assert.match((await command(args)).output, REFUSED, args.join(" "));
  }
});

test("a deploy or a key for the live Worker, or on the live database, is refused", async () => {
  for (const [worker, database] of [[live, live], [trial, live], [live, trial]]) {
    for (const args of [["deploy"], ["secret", "put", "PEPPER"], ["secret", "list", "--format", "json"]]) {
      assert.match((await command(args, { toml: renamed(worker, database) })).output, REFUSED, `${args.join(" ")} of ${worker} on ${database}`);
    }
  }
});

test("a Worker without a database is judged by its own name, and a database without a name is refused", async () => {
  const empty = (worker, more = "") => `name = "${worker}"\nmain = "empty.mjs"\ncompatibility_date = "2026-12-01"\n${more}`;
  assert.match((await command(["deploy"], { toml: empty(live) })).output, REFUSED);
  assert.match((await command(["deploy"], { toml: empty(trial, '[[d1_databases]]\nbinding = "DB"\n') })).output, REFUSED);
  assert.match((await command(["deploy"], { toml: empty(trial) })).output, /wrangler deploy failed/);
});

test("a deploy to a domain or a route of the account is refused", async () => {
  const own = renamed(trial, trial);
  for (const reach of ['routes = ["tv.example.com/*"]', 'route = "tv.example.com/*"', '[[routes]]\npattern = "tv.example.com"\ncustom_domain = true']) {
    // Either at the top, where such a line belongs to the Worker, or as a section of its own.
    assert.match((await command(["deploy"], { toml: own.replace(/^main = .*$/m, `$&\n${reach}`) })).output, REFUSED, reach);
    assert.match((await command(["deploy"], { toml: `${own}\n${reach}\n` })).output, REFUSED, reach);
  }
});

test("a command that names another Worker, a route or a domain by itself is refused", async () => {
  for (const more of [["--name", live], [`--name=${live}`], ["--env", "live"], ["-e", "live"], ["--route", "tv.example.com/*"], ["--routes=tv.example.com/*"], ["--domain", "tv.example.com"]]) {
    for (const args of [["deploy"], ["secret", "put", "PEPPER"]]) {
      assert.match((await command([...args, ...more], { toml: renamed(trial, trial) })).output, REFUSED, [...args, ...more].join(" "));
    }
  }
});

test("a deploy is judged by the configuration it names, and by the database whose id is in it", async () => {
  const other = join(folder, "other.toml");
  const deploy = async () => (await command(["deploy", "--config", other], { toml: renamed(trial, trial) })).output;
  writeFileSync(other, renamed(live, live));
  assert.match(await deploy(), REFUSED);
  // Without credentials the account cannot say whose id it is.
  writeFileSync(other, renamed(trial, trial).replace(/^database_name = .*$/m, '$&\ndatabase_id = "11111111-1111-4111-8111-111111111111"'));
  assert.match(await deploy(), /wrangler d1 list failed/);
  writeFileSync(other, renamed(trial, trial));
  assert.match(await deploy(), /wrangler deploy failed/);
});

test("a rehearsal named like the live Worker is refused, and so is anything else wrangler can do", async () => {
  assert.match((await command(["d1", "delete", live, "-y"], { name: live })).output, REFUSED);
  assert.match((await command(["d1", "delete", live, "-y"], { name: "" })).output, REFUSED);
  for (const args of [["delete"], ["rollback"], ["r2", "bucket", "list"]]) assert.match((await command(args)).output, REFUSED);
});

test("set up on the live project by mistake, nothing runs: its build deploys to that project's Worker", async () => {
  const toml = renamed(trial, trial);
  for (const args of [["deploy"], ["secret", "put", "PEPPER"], ["d1", "list", "--json"], ["room"], ...about(trial)]) {
    assert.match((await command(args, { toml, project: live })).output, REFUSED, args.join(" "));
    assert.doesNotMatch((await command(args, { toml, project: trial })).output, REFUSED, args.join(" "));
  }
});

test("its own names get past the guard", async () => {
  const { status, output } = await command(["d1", "delete", `${trial}-backup-1`, "-y"]);
  assert.doesNotMatch(output, REFUSED);
  assert.notEqual(status, 0);
  assert.match(output, /CLOUDFLARE_API_TOKEN|not logged in|login/i);
});

test("a question whose answer got lost is asked again; a command that may have changed something is not", async () => {
  const asked = [];
  const database = { name: trial, uuid: "22222222-2222-4222-8222-222222222222", version: "production" };
  const server = createServer((request, response) => {
    const query = request.url.endsWith("/query");
    if (query) asked.push(request.url);
    // The first two answers to a question get lost.
    const lost = query && asked.length < 3;
    response.writeHead(lost ? 503 : 200, { "Content-Type": "application/json" });
    const result = query ? [{ results: [{ n: 1 }], success: true, meta: { duration: 1 } }] : database;
    response.end(JSON.stringify({ success: !lost, errors: lost ? [{ code: 7500, message: "made-up trouble" }] : [], messages: [], result }));
  });
  await once(server.listen(0, "127.0.0.1"), "listening");
  const account = { CLOUDFLARE_API_BASE_URL: `http://127.0.0.1:${server.address().port}/client/v4`, CLOUDFLARE_API_TOKEN: "made-up", CLOUDFLARE_ACCOUNT_ID: "0".repeat(32) };
  const run = (sql) => command(["d1", "execute", trial, "--remote", "--json", "--command", sql], { toml: renamed(trial, trial), account });
  try {
    const { status, output } = await run("SELECT 1 AS n; PRAGMA quick_check");
    assert.equal(status, 0, output);
    assert.equal(asked.length, 3);
    for (const sql of ["DELETE FROM audit", "SELECT 1; DELETE FROM audit", "INSERT INTO meta (key, value) VALUES ('a', 1)"]) {
      asked.length = 0;
      assert.notEqual((await run(sql)).status, 0, sql);
      assert.equal(asked.length, 1, sql);
    }
  } finally {
    server.close();
  }
});

test("the account is asked for the names of its databases and for nothing else that is not the rehearsal's", async () => {
  const asked = [];
  const ids = { [live]: "11111111-1111-4111-8111-111111111111", [trial]: "22222222-2222-4222-8222-222222222222" };
  const server = createServer((request, response) => {
    asked.push(`${request.method} ${request.url}`);
    const result = /\/d1\/database\?/.test(request.url) ? Object.entries(ids).map(([name, uuid]) => ({ name, uuid })) : null;
    response.setHeader("Content-Type", "application/json");
    response.end(JSON.stringify({ success: result !== null, errors: [], messages: [], result }));
  });
  await once(server.listen(0, "127.0.0.1"), "listening");
  const account = { CLOUDFLARE_API_BASE_URL: `http://127.0.0.1:${server.address().port}/client/v4`, CLOUDFLARE_API_TOKEN: "made-up", CLOUDFLARE_ACCOUNT_ID: "0".repeat(32) };
  const toml = renamed(trial, trial);
  const onDatabase = (id) => toml.replace(/^database_name = .*$/m, `$&\ndatabase_id = "${id}"`);
  try {
    const { output: names } = await command(["d1", "list", "--json"], { toml, account });
    assert.deepEqual(JSON.parse(names).map((each) => each.name), [trial]);
    assert.equal((await command(["room"], { toml, account })).output.trim(), "2");
    for (const args of [["deploy"], ["secret", "put", "PEPPER"]]) assert.match((await command(args, { toml: onDatabase(ids[live]), account })).output, REFUSED);
    for (const args of about(live)) assert.match((await command(args, { toml, account })).output, REFUSED);
    assert.deepEqual([...new Set(asked.map((each) => each.replace(/\?.*/, "")))], [`GET /client/v4/accounts/${"0".repeat(32)}/d1/database`]);

    asked.length = 0;
    await command(["secret", "list", "--format", "json"], { toml: onDatabase(ids[trial]), account });
    assert.match(asked.at(-1), new RegExp(`/workers/scripts/${trial}/secrets`));
  } finally {
    server.close();
  }
});
