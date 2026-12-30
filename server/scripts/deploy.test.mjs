// Tests for deploy.mjs and the copy it makes first. Run: npm run test:deploy
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawn, spawnSync } from "node:child_process";
import { once } from "node:events";
import { copyFileSync, existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";
import { join } from "node:path";
import { DatabaseSync } from "node:sqlite";
import { schemaDifferences, schemaOf } from "./copy.mjs";
import { LIVE, MIGRATIONS, backups, change, commands, databases, deploy, marks, project, query, real, steps, whole } from "./fake-project.mjs";

test("a first deploy creates both keys, then migrates, and has nothing to copy", () => {
  const at = project({ live: null });
  const { status, calls } = deploy(at, { secrets: "" });
  assert.equal(status, 0);
  assert.deepEqual(commands(calls), [
    "d1 list --json",
    "deploy",
    "secret list --format json",
    "secret put PEPPER",
    "secret put SOURCE_KEY",
    `d1 migrations apply ${LIVE} --remote`,
  ]);
  assert.deepEqual(databases(at), [LIVE]);
});

test("the build of another Cloudflare project asks nothing of the account, and touches nothing", () => {
  const at = project();
  const before = whole(at, LIVE);
  const other = deploy(at, { env: { WRANGLER_CI_OVERRIDE_NAME: `${LIVE}-prova` } });
  assert.equal(other.status, 1);
  assert.deepEqual(commands(other.calls), []);
  assert.match(other.output, /belongs to the project zumros-tv-prova/);
  assert.deepEqual(databases(at), [LIVE]);
  assert.deepEqual(whole(at, LIVE), before);
  const own = deploy(at, { env: { WRANGLER_CI_OVERRIDE_NAME: LIVE } });
  assert.equal(own.status, 0, own.output);
});

test("wrangler's own commands, without the deploy script, put no other project's Worker on the live database", async () => {
  const at = project();
  mkdirSync(join(at.root, "admin/dist"), { recursive: true });
  writeFileSync(join(at.root, "admin/dist/index.html"), "");
  writeFileSync(join(at.server, "src/index.ts"), "export class RoomObject {}\nexport class InboxObject {}\nexport default { fetch: () => new Response() };\n");
  const asked = [];
  const cloudflare = createServer((request, response) => {
    asked.push(`${request.method} ${request.url.replace(/^.*\/accounts\/0+/, "")}`);
    response.writeHead(404, { "Content-Type": "application/json" });
    response.end(JSON.stringify({ success: false, errors: [{ code: 10007, message: "made-up account" }], messages: [], result: null }));
  });
  await once(cloudflare.listen(0, "127.0.0.1"), "listening");
  const wrangler = async (args, project) => {
    const env = { PATH: process.env.PATH, HOME: at.tmp, CI: "1", WRANGLER_SEND_METRICS: "false", CLOUDFLARE_API_BASE_URL: `http://127.0.0.1:${cloudflare.address().port}/client/v4`, CLOUDFLARE_API_TOKEN: "made-up", CLOUDFLARE_ACCOUNT_ID: "0".repeat(32) };
    if (project) env.WRANGLER_CI_OVERRIDE_NAME = project;
    const child = spawn(join(real, "node_modules/.bin/wrangler"), args, { cwd: at.server, env, stdio: ["ignore", "pipe", "pipe"] });
    let output = "";
    for (const stream of [child.stdout, child.stderr]) stream.setEncoding("utf8").on("data", (piece) => (output += piece));
    const [status] = await once(child, "close");
    return { status, output };
  };
  try {
    for (const args of [["deploy"], ["versions", "upload"]]) {
      const { status, output } = await wrangler(args, `${LIVE}-prova`);
      assert.notEqual(status, 0);
      assert.match(output, /belongs to the project zumros-tv-prova/, args.join(" "));
      assert.deepEqual(asked, [], args.join(" "));
    }
    // The project's own build, and one outside Cloudflare, get as far as they did without the lock.
    for (const own of [LIVE, undefined]) {
      const { status, output } = await wrangler(["deploy", "--dry-run"], own);
      assert.equal(status, 0, output);
    }
  } finally {
    cloudflare.close();
  }
});

test("each generated key is base64 of 32 random bytes, and the two differ", () => {
  const { calls, output } = deploy(project({ live: null }), { secrets: "" });
  const values = calls.filter((call) => call.args[1] === "put").map((call) => call.stdin.trim());
  assert.equal(values.length, 2);
  for (const value of values) {
    assert.match(value, /^[A-Za-z0-9+/]{43}=$/);
    assert.equal(Buffer.from(value, "base64").length, 32);
    assert.ok(!output.includes(value));
  }
  assert.notEqual(values[0], values[1]);
  assert.match(output, /PEPPER/);
});

test("waiting migrations run only after a whole copy, and before the new code", () => {
  const at = project();
  const before = whole(at, LIVE);
  const { status, output, calls } = deploy(at);
  assert.equal(status, 0, output);
  const [backup] = backups(at);
  assert.deepEqual(
    steps(calls).map((line) => line.replace(/\S+copy\.sql/, "FILE")),
    [
      "d1 list --json",
      `d1 create ${backup} --location eeur`,
      `d1 execute ${backup} --remote --yes --file FILE`,
      `d1 time-travel info ${LIVE} --json`,
      `d1 migrations apply ${LIVE} --remote`,
      "d1 list --json",
      "deploy --config wrangler.deploy.toml",
      "secret list --format json",
    ],
  );
  assert.ok(!existsSync(join(at.server, "wrangler.deploy.toml")));
  assert.deepEqual(whole(at, backup), before);
  assert.deepEqual(marks(at, backup), [`copied:${backup}`, `deployed:${backup}`]);
  assert.equal(query(at, LIVE, "SELECT name FROM d1_migrations").length, MIGRATIONS.length);
  assert.match(output, new RegExp(`${backup} holds a whole copy of zumros-tv: 13 tables, \\d+ rows, sha256 [0-9a-f]{16}\\.`));
  assert.match(output, /0000-made-up-bookmark/);
});

test("a database that keeps a definition without its comments holds the same definition", () => {
  const at = project();
  const { status, output } = deploy(at, { fault: "comments:dropped" });
  assert.equal(status, 0, output);
  const [backup] = backups(at);
  const comments = (name) => query(at, name, "SELECT sql FROM sqlite_schema WHERE name = 'users'")[0].sql.includes("--");
  assert.deepEqual([comments(LIVE), comments(backup)], [true, false]);
  assert.match(output, /holds a whole copy/);
});

test("two definitions are the same whatever their spacing and comments, and only then", () => {
  const same = (one, other) => {
    const [a, b] = [one, other].map((sql) => schemaOf(() => [[{ type: "table", name: "t", sql }]]));
    return schemaDifferences(a, b).length === 0;
  };
  const table = "CREATE TABLE t (\n  a TEXT, -- the app's \"own\" -- note\n  b TEXT DEFAULT 'it''s -- /* here' /* one\n two */ -- last\n)";
  assert.ok(same(table, "CREATE TABLE t ( a TEXT, b TEXT DEFAULT 'it''s -- /* here' )"));
  assert.ok(!same(table, "CREATE TABLE t ( a TEXT, b TEXT DEFAULT 'it''s -- /* there' )"));
  assert.ok(!same(table, "CREATE TABLE t ( a TEXT, b TEXT )"));
  assert.ok(!same('CREATE TABLE t ("a--b" TEXT)', 'CREATE TABLE t ("a--c" TEXT)'));
});

test("nothing of the data, and no way to it, reaches the log or stays on the disk", () => {
  for (const fault of ["", "answer:cut", "answer-lacks:users", "import-then:DELETE FROM audit"]) {
    const at = project();
    const { output, status } = deploy(at, { fault });
    assert.equal(status === 0, fault === "", output);
    assert.doesNotMatch(output, /verifier|token-|sealed|lists\.example|Zümra|Yiğit|yigit|Salon|code-hash|u-user/);
    assert.deepEqual(readdirSync(at.tmp), []);
  }
});

test("the same server code again makes no other copy; asking for one, or other code, does", () => {
  const at = project();
  deploy(at);
  assert.equal(backups(at).length, 1);
  const again = deploy(at);
  assert.equal(again.status, 0, again.output);
  assert.deepEqual(steps(again.calls), ["d1 list --json", "d1 list --json", "deploy --config wrangler.deploy.toml", "secret list --format json"]);
  assert.match(again.output, /no new copy/);
  // A copy's name has the second in it.
  spawnSync("sleep", ["1.1"]);
  assert.equal(deploy(at, { env: { ZUMROS_BACKUP: "1" } }).status, 0);
  assert.equal(backups(at).length, 2);
  spawnSync("sleep", ["1.1"]);
  writeFileSync(join(at.server, "src/index.ts"), "export default { changed: true };\n");
  const changed = deploy(at);
  assert.equal(changed.status, 0, changed.output);
  assert.equal(backups(at).length, 3);
  assert.ok(!commands(changed.calls).some((line) => line.startsWith("d1 migrations")));
  assert.deepEqual(whole(at, backups(at)[2]), whole(at, LIVE));
  spawnSync("sleep", ["1.1"]);
  const config = readFileSync(join(at.server, "wrangler.toml"), "utf8");
  writeFileSync(join(at.server, "wrangler.toml"), config.replace(/^MAX_USERS = .*/m, 'MAX_USERS = "3"'));
  assert.equal(deploy(at).status, 0);
  assert.equal(backups(at).length, 4, "other settings");
});

test("migrations that still wait after a failed deploy get a copy of the data as it is then", () => {
  const at = project();
  assert.notEqual(deploy(at, { fault: "fail:d1 migrations" }).status, 0);
  change(at, LIVE, "INSERT INTO audit (at, action) VALUES (3, 'since')");
  const before = whole(at, LIVE);
  spawnSync("sleep", ["1.1"]);
  assert.equal(deploy(at).status, 0);
  assert.equal(backups(at).length, 2);
  assert.deepEqual(whole(at, backups(at)[1]), before);
});

test("a live database that Time Travel took back is copied before it is migrated again", () => {
  const at = project();
  deploy(at);
  copyFileSync(join(at.cloud, `${backups(at)[0]}.sqlite`), join(at.cloud, `${LIVE}.sqlite`));
  change(at, LIVE, "UPDATE users SET display_name = 'Later'");
  const { status, output } = deploy(at);
  assert.equal(status, 0, output);
  assert.equal(backups(at).length, 2);
  assert.ok(query(at, backups(at)[1], "SELECT display_name FROM users").every((user) => user.display_name === "Later"));
  assert.equal(query(at, LIVE, "SELECT name FROM d1_migrations").length, MIGRATIONS.length);
});

test("a copy counts only once it is whole, and only until its deploy went live", () => {
  for (const [name, fault] of [["not finished", "import-then:DELETE FROM users WHERE id = 'u-none'; DELETE FROM source_access"], ["not filled", `fail:d1 execute ${LIVE}-backup`], ["never deployed", "fail:deploy"]]) {
    const at = project({ live: MIGRATIONS.length });
    assert.notEqual(deploy(at, { fault }).status, 0, name);
    const [first] = backups(at);
    change(at, LIVE, "INSERT INTO audit (at, action) VALUES (3, 'since')");
    const before = whole(at, LIVE);
    spawnSync("sleep", ["1.1"]);
    const { status, output } = deploy(at);
    assert.equal(status, 0, output);
    assert.equal(backups(at).length, 2, name);
    assert.deepEqual(whole(at, backups(at)[1]), before, name);
    assert.match(output, new RegExp(`Older copies: ${first}${name === "never deployed" ? "\\." : " \\(not finished; it can be deleted\\)"}`), name);
  }
});

test("a row longer than D1's longest statement is copied like any other", () => {
  const at = project();
  // What the app stores once somebody has renumbered 5,000 channels; and quotes, a line break and
  // a written-out one, and characters of four bytes, at every place a piece could end.
  const order = JSON.stringify({ schema: 1, numbers: Object.fromEntries(Array.from({ length: 5000 }, (_, i) => [`key-${i}-0123456789abcdef`, i])) });
  const odd = "'\n\\n;😀--é".repeat(20_001);
  const db = new DatabaseSync(join(at.cloud, `${LIVE}.sqlite`));
  db.prepare("UPDATE documents SET body = ? WHERE name = 'lineup:s-1'").run(order);
  db.prepare("INSERT INTO documents VALUES ('u-admin', 'odd', 1, 1, ?), ('u-admin', 'next', 1, 1, 'x')").run(odd);
  db.prepare("INSERT INTO audit (at, action, detail) VALUES (4, 'long', ?)").run(odd);
  const before = whole(at, LIVE);
  const { status, output } = deploy(at);
  assert.equal(status, 0, output);
  assert.deepEqual(whole(at, backups(at)[0]), before);
});

/** The live database and the running code are exactly as they were. */
function nothingHappened(at, before, { status, calls, output }, message) {
  assert.notEqual(status, 0, output);
  assert.match(output, message);
  assert.ok(!commands(calls).some((line) => line.startsWith("deploy")), "the new code was deployed");
  assert.ok(!commands(calls).some((line) => line.startsWith("d1 migrations")), "production was migrated");
  assert.deepEqual(whole(at, LIVE), before);
}

for (const [name, fault, message] of [
  ["the database names cannot be read", "names:unreadable", /Could not read the account's database names; stopping/],
  ["the account's databases cannot be listed", "fail:d1 list", /wrangler d1 list failed: .* planted reason; stopping/],
  ["the live database cannot be read", `unreadable:${LIVE}`, new RegExp(`d1 execute ${LIVE} failed; stopping`)],
  ["the answer breaks off", "answer:cut", /Could not read zumros-tv; stopping/],
  ["the answer lacks a row", "answer-lacks:devices", /zumros-tv was not read whole: devices: 3 rows against 2/],
  ["the answer lacks a row that others name", "answer-lacks:users", /What zumros-tv holds cannot be loaded; stopping/],
  ["no database can be made", "fail:d1 create", new RegExp(`d1 create ${LIVE}-backup-\\S+ failed; stopping`)],
  ["the copy cannot be filled", `fail:d1 execute ${LIVE}-backup`, new RegExp(`d1 execute ${LIVE}-backup-\\S+ failed; stopping`)],
  ["the copy lacks a row", "import-then:DELETE FROM source_access WHERE user_id = 'u-user'", /is not the same as zumros-tv: source_access: 2 rows against 1/],
  ["the copy has another value", "import-then:UPDATE documents SET body = '{}' WHERE rev = 9", /documents: 2 rows, but not the same ones/],
  ["the copy lacks an index", "import-then:DROP INDEX devices_by_user", /index devices_by_user is missing/],
  ["the copy has another index", "import-then:DROP INDEX devices_by_user; CREATE INDEX devices_by_user ON devices (name)", /index devices_by_user has another definition/],
  ["the copy has a table too many", "import-then:CREATE TABLE leftover (id TEXT)", /table leftover is not expected/],
  ["the bookmark cannot be read", "fail:d1 time-travel", /d1 time-travel info failed: A request to \/accounts\/…\/d1 failed\. planted reason; stopping/],
  ["somebody writes during every reading", "busy:4", /was written to during each of 3 readings; stopping/],
]) {
  test(`${name}: production and the running code stay as they were`, () => {
    const at = project();
    const before = whole(at, LIVE);
    const result = deploy(at, { fault });
    if (fault.startsWith("busy:")) before.rows = whole(at, LIVE).rows;
    nothingHappened(at, before, result, message);
    assert.ok(result.calls.length > 0);
  });
}

test("somebody writes during the first reading only: the next one is taken", () => {
  const at = project();
  const { status, output } = deploy(at, { fault: "busy:1" });
  assert.equal(status, 0, output);
  assert.match(output, /trying again/);
  assert.equal(query(at, backups(at)[0], "SELECT * FROM audit WHERE action LIKE 'somebody%'").length, 1);
});

test("an account with no room for a copy stops before production, and says so", () => {
  const at = project();
  const before = whole(at, LIVE);
  for (let i = 0; i < 9; i++) writeFileSync(join(at.cloud, `another-${i}.sqlite`), "");
  nothingHappened(at, before, deploy(at), /You have reached the maximum number of databases[\s\S]*d1 create \S+ failed; stopping/);
});

test("without room, the log still says which copies there are to choose from", () => {
  const at = project();
  deploy(at, { fault: "fail:deploy" });
  for (let i = 0; i < 8; i++) writeFileSync(join(at.cloud, `another-${i}.sqlite`), "");
  const { status, output } = deploy(at);
  assert.notEqual(status, 0);
  assert.match(output, new RegExp(`Older copies: ${backups(at)[0]}\\.`));
});

test("a database that the account lists no longer never makes wrangler make an empty one", () => {
  const { status, calls, output } = deploy(project(), { fault: `list-loses:${LIVE}` });
  assert.notEqual(status, 0);
  assert.match(output, /zumros-tv is not in the account's list; stopping/);
  assert.ok(!commands(calls).some((line) => line.startsWith("deploy")));
});

test("a migration that fails on the data, or leaves it broken, never reaches production", () => {
  for (const [sql, message] of [
    ["ALTER TABLE users DROP COLUMN no_such_column;", /9999_bad\.sql fails on a copy of the data/],
    ["CREATE UNIQUE INDEX one_device ON devices (user_id);", /9999_bad\.sql fails on a copy of the data/],
    ["PRAGMA defer_foreign_keys = TRUE; DELETE FROM users WHERE id = 'u-user';", /9999_bad\.sql fails on a copy of the data/],
    ["COMMIT; PRAGMA foreign_keys = OFF; DELETE FROM users WHERE id = 'u-user'; BEGIN;", /leave a copy of the data broken \(\d+ dangling references/],
  ]) {
    const at = project();
    const before = whole(at, LIVE);
    writeFileSync(join(at.server, "migrations/9999_bad.sql"), sql);
    nothingHappened(at, before, deploy(at), message);
  }
});

test("tables that are not as the new code needs them stop the deploy, and stop it again", () => {
  for (const [fault, message] of [
    ["migrate-then:DROP INDEX sources_by_owner", /index sources_by_owner is missing/],
    ["migrate-then:ALTER TABLE audit ADD COLUMN another TEXT", /table audit has another definition/],
  ]) {
    const at = project();
    for (const again of [false, true]) {
      if (again) spawnSync("sleep", ["1.1"]);
      const { status, calls, output } = deploy(at, again ? {} : { fault });
      assert.notEqual(status, 0);
      assert.ok(!commands(calls).some((line) => line.startsWith("deploy")));
      assert.match(output, message);
      assert.match(output, /The new code is not deployed\. The data from before is in zumros-tv-backup-/);
    }
  }
});

test("a table and an index that somebody made by hand are no reason to stop", () => {
  const at = project();
  change(at, LIVE, "CREATE TABLE by_hand (id TEXT); CREATE INDEX by_hand_too ON devices (name)");
  const { status, output } = deploy(at);
  assert.equal(status, 0, output);
});

test("a row may name one that comes after it", () => {
  const at = project();
  change(at, LIVE, "CREATE TABLE chain (id INTEGER PRIMARY KEY, next INTEGER REFERENCES chain (id)); "
    + "INSERT INTO chain VALUES (2, NULL), (1, 2)");
  const { status, output } = deploy(at);
  assert.equal(status, 0, output);
  assert.deepEqual(query(at, backups(at)[0], "SELECT id, next FROM chain ORDER BY id"), [{ id: 1, next: 2 }, { id: 2, next: null }]);
});

test("a failed migration leaves the running code in place", () => {
  const { status, calls } = deploy(project(), { fault: "fail:d1 migrations" });
  assert.notEqual(status, 0);
  assert.ok(!commands(calls).some((line) => line.startsWith("deploy")));
});

test("a live database that has lost every table is no first deploy when there are copies of it", () => {
  const at = project();
  deploy(at);
  writeFileSync(join(at.cloud, `${LIVE}.sqlite`), "");
  const { status, calls, output } = deploy(at);
  assert.notEqual(status, 0);
  assert.deepEqual(steps(calls), ["d1 list --json"]);
  assert.match(output, /zumros-tv holds no table, but there are copies of it: zumros-tv-backup-\S+; stopping/);
});

test("a database that the first deploy left empty is migrated without a copy", () => {
  const at = project({ live: null });
  writeFileSync(join(at.cloud, `${LIVE}.sqlite`), "");
  const { status, output } = deploy(at);
  assert.equal(status, 0, output);
  assert.deepEqual(databases(at), [LIVE]);
  assert.equal(query(at, LIVE, "SELECT name FROM d1_migrations").length, MIGRATIONS.length);
});

test("a database name that the account lacks never makes an empty database beside the real one", () => {
  const at = project();
  const config = join(at.server, "wrangler.toml");
  writeFileSync(config, readFileSync(config, "utf8").replace(/^database_name = .*$/m, `database_name = "${LIVE}-typo"`));
  const { status, calls, output } = deploy(at);
  assert.notEqual(status, 0);
  assert.deepEqual(commands(calls), ["d1 list --json"]);
  assert.match(output, /There is no database called zumros-tv-typo, but this account has zumros-tv; stopping/);
});

test("only the missing key is created, and none after a failure", () => {
  const put = (result) => commands(result.calls).filter((command) => command.startsWith("secret put"));
  assert.deepEqual(put(deploy(project(), { secrets: "PEPPER" })), ["secret put SOURCE_KEY"]);
  assert.deepEqual(put(deploy(project())), []);
  for (const fault of ["fail:deploy", "fail:secret list"]) {
    const result = deploy(project({ live: null }), { secrets: "", fault });
    assert.notEqual(result.status, 0);
    assert.deepEqual(put(result), []);
  }
  const { status, calls } = deploy(project({ live: null }), { secrets: "", fault: "fail:secret put PEPPER" });
  assert.notEqual(status, 0);
  assert.ok(!commands(calls).some((command) => command.startsWith("d1 migrations")));
});

test("a deploy keeps the settings its owner made in the dashboard", () => {
  const config = readFileSync(join(real, "wrangler.toml"), "utf8");
  assert.match(config.split("\n[")[0], /^keep_vars = true$/m);
});
