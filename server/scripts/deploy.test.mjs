// Tests for deploy.mjs and the copy it makes first. Run: npm run test:deploy
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { readFileSync, readdirSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { LIVE, MIGRATIONS, backups, change, commands, databases, deploy, project, query, real, steps, whole } from "./fake-project.mjs";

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
      `d1 export ${LIVE} --remote --output FILE`,
      `d1 create ${backup} --location eeur`,
      `d1 execute ${backup} --remote --yes --file FILE`,
      `d1 time-travel info ${LIVE} --json`,
      `d1 migrations apply ${LIVE} --remote`,
      "deploy",
      "secret list --format json",
    ],
  );
  assert.deepEqual(whole(at, backup), before);
  assert.equal(query(at, LIVE, "SELECT name FROM d1_migrations").length, MIGRATIONS.length);
  assert.match(output, new RegExp(`${backup} holds a whole copy of zumros-tv: 13 tables, \\d+ rows, sha256 [0-9a-f]{16}\\.`));
  assert.match(output, /0000-made-up-bookmark/);
});

test("nothing of the data, and no way to it, reaches the log or stays on the disk", () => {
  // SQLite quotes the text it stumbled over: the last fault ends the export inside a device's name.
  for (const fault of ["", "export-cut:0.5", "export-cut:0.62", "import-then:DELETE FROM audit", "export-cut-after:'Salon ''TV''"]) {
    const at = project();
    const { output, status } = deploy(at, { fault });
    assert.equal(status === 0, fault === "", output);
    assert.doesNotMatch(output, /verifier|token-|sealed|lists\.example|Zümra|Yiğit|yigit|Salon|signed\.invalid|code-hash|u-user/);
    assert.deepEqual(readdirSync(at.tmp), []);
  }
});

test("the same server code again makes no other copy; asking for one, or other code, does", () => {
  const at = project();
  deploy(at);
  assert.equal(backups(at).length, 1);
  const again = deploy(at);
  assert.equal(again.status, 0, again.output);
  assert.deepEqual(steps(again.calls), ["d1 list --json", "deploy", "secret list --format json"]);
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

/** The live database and the running code are exactly as they were. */
function nothingHappened(at, before, { status, calls, output }, message) {
  assert.notEqual(status, 0, output);
  assert.match(output, message);
  assert.ok(!commands(calls).includes("deploy"), "the new code was deployed");
  assert.ok(!commands(calls).some((line) => line.startsWith("d1 migrations")), "production was migrated");
  assert.deepEqual(whole(at, LIVE), before);
}

for (const [name, fault, message] of [
  ["the database names cannot be read", "names:unreadable", /Could not read the account's database names; stopping/],
  ["the account's databases cannot be listed", "fail:d1 list", /d1 list failed; stopping/],
  ["the live database cannot be read", `unreadable:${LIVE}`, /d1 execute failed; stopping/],
  ["the export fails", "fail:d1 export", /d1 export failed; stopping/],
  ["the export breaks off early", "export-cut:0.2", /cannot be loaded; stopping|is not whole/],
  ["the export breaks off in the middle of a row", "export-cut:0.62", /cannot be loaded; stopping|is not whole/],
  ["the export lacks a row", `export-drops:INSERT INTO "devices"`, /The export of zumros-tv is not whole: devices: 3 rows against 0/],
  ["the export lacks an index", "export-drops:CREATE INDEX history_by_user", /is not whole: index history_by_user is missing/],
  ["the export lacks the counters", `export-drops:INSERT INTO "sqlite_sequence"`, /is not whole: sqlite_sequence/],
  ["no database can be made", "fail:d1 create", /d1 create failed; stopping/],
  ["the copy cannot be filled", `fail:d1 execute ${LIVE}-backup`, /d1 execute failed; stopping/],
  ["the copy lacks a row", "import-then:DELETE FROM source_access WHERE user_id = 'u-user'", /is not the same as zumros-tv: source_access: 2 rows against 1/],
  ["the copy has another value", "import-then:UPDATE documents SET body = '{}' WHERE rev = 9", /documents: 2 rows, but not the same ones/],
  ["the copy lacks an index", "import-then:DROP INDEX devices_by_user", /index devices_by_user is missing/],
  ["the copy has another index", "import-then:DROP INDEX devices_by_user; CREATE INDEX devices_by_user ON devices (name)", /index devices_by_user has another definition/],
  ["the copy has a table too many", "import-then:CREATE TABLE leftover (id TEXT)", /table leftover is not expected/],
  ["the bookmark cannot be read", "fail:d1 time-travel", /d1 time-travel failed; stopping/],
  ["somebody writes during every export", "busy:3", /was written to during each of 3 exports; stopping/],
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

test("somebody writes during the first export only: the next one is taken", () => {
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
  nothingHappened(at, before, deploy(at), /You have reached the maximum number of databases[\s\S]*d1 create failed; stopping/);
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

test("a migration that ends otherwise than on the copy stops before the new code", () => {
  const at = project();
  const { status, calls, output } = deploy(at, { fault: "migrate-then:DROP INDEX sources_by_owner" });
  assert.notEqual(status, 0);
  assert.ok(!commands(calls).includes("deploy"));
  assert.match(output, /index sources_by_owner is missing\. The new code is not deployed\. The data from before is in zumros-tv-backup-/);
});

test("a failed migration leaves the running code in place", () => {
  const { status, calls } = deploy(project(), { fault: "fail:d1 migrations" });
  assert.notEqual(status, 0);
  assert.ok(!commands(calls).includes("deploy"));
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
