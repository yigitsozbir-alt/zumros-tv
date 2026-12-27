// Tests for a restore: restore.mjs, and deploy.mjs carrying it out. Run: npm run test:deploy
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { LIVE, MIGRATIONS, backups, change, commands, databases, deploy, marks, nextSecond, project, query, whole } from "./fake-project.mjs";

/** Writes the restore into the project the way a person would, with the script itself. */
function askRestore(at, ...names) {
  nextSecond(at);
  const result = spawnSync(process.execPath, [join(at.server, "scripts/restore.mjs"), ...names], { encoding: "utf8", env: { ...process.env, NODE_NO_WARNINGS: "1" } });
  const file = join(at.server, "restore.json");
  return { status: result.status, output: result.stdout + result.stderr, request: existsSync(file) ? JSON.parse(readFileSync(file, "utf8")) : null };
}

/** A deployed version, then the damage: a device revoked, an account disabled, a table emptied. */
function damaged() {
  const at = project();
  deploy(at);
  const [backup] = backups(at);
  change(at, LIVE, `
    UPDATE devices SET revoked_at = 99 WHERE id = 'd-lost';
    UPDATE users SET disabled = 1 WHERE id = 'u-user';
    INSERT INTO devices (id, user_id, name, platform, token_hash, created_at, last_seen_at) VALUES ('d-new', 'u-user', 'Yeni', 'android-tv', 'token-new', 8, 8);
    INSERT INTO devices (id, user_id, name, platform, token_hash, created_at, last_seen_at, revoked_at) VALUES ('x''); DELETE FROM users; --', 'u-user', 'Bozuk', 'web', 'token-odd', 8, 8, 9);
    DELETE FROM documents;
    UPDATE meta SET value = 57 WHERE key = 'catalog_rev';`);
  return { at, backup, broken: whole(at, LIVE), kept: whole(at, backup) };
}

test("a restore moves the Worker to a new database made from the copy; the other two stay as they are", () => {
  const { at, backup, broken, kept } = damaged();
  const asked = askRestore(at, backup);
  assert.equal(asked.status, 0, asked.output);
  assert.deepEqual({ ...asked.request, into: "" }, { from: backup, into: "", damaged: LIVE });
  const { into } = asked.request;
  const started = Math.floor(Date.now() / 1000);
  const { status, output, calls } = deploy(at);
  assert.equal(status, 0, output);

  assert.equal(readFileSync(join(at.cloud, "live.txt"), "utf8"), into);
  assert.deepEqual(whole(at, LIVE), broken);
  assert.deepEqual(whole(at, backup), kept);
  // The copy is from before the migrations; the new code gets the schema it needs.
  assert.equal(query(at, into, "SELECT name FROM d1_migrations").length, MIGRATIONS.length);
  assert.ok(!commands(calls).some((line) => line.includes(`migrations apply ${LIVE} `)));

  assert.deepEqual(query(at, into, "SELECT id, disabled FROM users ORDER BY id"), [{ id: "u-admin", disabled: 0 }, { id: "u-user", disabled: 1 }]);
  assert.deepEqual(query(at, into, "SELECT id FROM devices WHERE revoked_at IS NULL"), [{ id: "d-tv" }]);
  assert.deepEqual(query(at, into, "SELECT revoked_at FROM devices WHERE id = 'd-old'"), [{ revoked_at: 5 }]);
  assert.deepEqual(query(at, into, "SELECT hash FROM codes UNION ALL SELECT code_hash FROM pairings"), []);
  assert.deepEqual(query(at, into, "SELECT body FROM documents ORDER BY name"), [{ body: '{"order":[3,1,2]}' }, { body: '{"schema":1}' }]);
  // Later than any number a device has seen, the damaged database's included.
  assert.ok(query(at, into, "SELECT value FROM meta WHERE key = 'catalog_rev'")[0].value >= started);
  assert.ok(query(at, into, "SELECT min(rev) AS rev FROM documents")[0].rev >= started);
  assert.ok(query(at, into, "SELECT value FROM meta WHERE key = 'catalog_changed_at'")[0].value >= started * 1000);
  assert.deepEqual(query(at, into, "SELECT detail FROM audit WHERE action = 'database.restore'"), [{ detail: JSON.stringify({ from: backup }) }]);
  assert.match(output, /Revoked again: 2 devices; disabled again: 1 accounts/);
  assert.deepEqual(marks(at, into), [`restored:${into}:${backup}`]);
});

test("a deploy after a restore restores nothing again", () => {
  const { at, backup } = damaged();
  const { into } = askRestore(at, backup).request;
  deploy(at);
  change(at, into, "INSERT INTO documents VALUES ('u-user', 'later', 1, 1, '{}')");
  const { status, output } = deploy(at);
  assert.equal(status, 0, output);
  assert.equal(query(at, into, "SELECT * FROM documents WHERE name = 'later'").length, 1);
  assert.equal(query(at, into, "SELECT * FROM audit WHERE action = 'database.restore'").length, 1);
});

test("a restore can be taken back by naming the earlier database again", () => {
  const { at, backup, broken } = damaged();
  const config = readFileSync(join(at.server, "wrangler.toml"), "utf8");
  askRestore(at, backup);
  deploy(at);
  writeFileSync(join(at.server, "wrangler.toml"), config);
  const refused = deploy(at);
  assert.notEqual(refused.status, 0);
  assert.match(refused.output, /restore\.json makes zumros-tv-restored-\S+, but wrangler\.toml names zumros-tv; stopping/);
  assert.deepEqual(commands(refused.calls), ["d1 list --json"]);
  spawnSync("rm", [join(at.server, "restore.json")]);
  const { status, output } = deploy(at);
  assert.equal(status, 0, output);
  assert.equal(readFileSync(join(at.cloud, "live.txt"), "utf8"), LIVE);
  assert.deepEqual(whole(at, LIVE), broken);
});

test("an unfinished restore is never taken for a finished one", () => {
  for (const fault of [`fail:d1 execute ${LIVE}-restored`, "import-then:DELETE FROM users WHERE id = 'u-none'; DELETE FROM source_access"]) {
    const { at, backup, broken } = damaged();
    askRestore(at, backup);
    const first = deploy(at, { fault });
    assert.notEqual(first.status, 0, first.output);
    const second = deploy(at);
    assert.notEqual(second.status, 0);
    // The whole request again: by itself the next one would take the unfinished database for the damaged one.
    assert.match(second.output, new RegExp(`${LIVE}-restored-\\S+ was not finished as a copy of ${backup}; stopping\\. Ask again: node scripts/restore\\.mjs ${backup} ${LIVE}\\n`));
    assert.ok(![...commands(first.calls), ...commands(second.calls)].some((line) => line.startsWith("deploy")));
    assert.deepEqual(whole(at, LIVE), broken);
  }
});

test("a copy of a restored database is not itself taken for a finished restore", () => {
  const { at, backup } = damaged();
  askRestore(at, backup);
  deploy(at);
  const [, second] = (deploy(at, { env: { ZUMROS_BACKUP: "1" } }), backups(at));
  spawnSync("sleep", ["1.1"]);
  askRestore(at, second ?? backups(at).at(-1));
  assert.notEqual(deploy(at, { fault: `fail:d1 execute ${LIVE}-restored` }).status, 0);
  assert.match(deploy(at).output, /was not finished as a copy of/);
});

const UNKNOWN = /is not known for certain: check Cihazlar and Kullanıcılar/;

test("a live database that is gone altogether is restored too", () => {
  const { at, backup } = damaged();
  const { into } = askRestore(at, backup).request;
  spawnSync("rm", [join(at.cloud, `${LIVE}.sqlite`)]);
  const { status, output } = deploy(at);
  assert.equal(status, 0, output);
  assert.equal(readFileSync(join(at.cloud, "live.txt"), "utf8"), into);
  assert.deepEqual(databases(at), [backup, into].sort());
  assert.match(output, UNKNOWN);
  assert.equal(query(at, into, "SELECT id FROM devices WHERE revoked_at IS NULL").length, 2);
});

test("a restore says when it cannot know everything that was revoked since, and does again what it knows", () => {
  for (const [what, harm, revoked, disabled] of [
    ["the damaged database cannot be read", null, 0, 0],
    ["a device is gone from it", "DELETE FROM devices WHERE id = 'd-tv'", 2, 1],
    ["an account is gone from it", "DELETE FROM source_access; DELETE FROM users WHERE id = 'u-admin'", 2, 1],
    ["the table of devices is gone from it", "DROP TABLE devices", 0, 1],
    ["nothing is missing", "SELECT 1", 2, 1],
  ]) {
    const { at, backup } = damaged();
    askRestore(at, backup);
    if (harm) change(at, LIVE, `PRAGMA foreign_keys = OFF; ${harm}`);
    const { status, output } = deploy(at, harm ? {} : { fault: `unreadable:${LIVE}` });
    assert.equal(status, 0, output);
    assert.equal(UNKNOWN.test(output), what !== "nothing is missing", what);
    assert.match(output, new RegExp(`Revoked again: ${revoked} devices; disabled again: ${disabled} accounts`), what);
  }
});

test("a restore that takes an unfinished one for the damaged database says that it knows nothing", () => {
  const { at, backup } = damaged();
  askRestore(at, backup);
  deploy(at, { fault: "import-then:DELETE FROM users WHERE id = 'u-none'; DELETE FROM source_access" });
  spawnSync("sleep", ["1.1"]);
  assert.match(askRestore(at, backup).request.damaged, /-restored-/);
  const { status, output } = deploy(at);
  assert.equal(status, 0, output);
  assert.match(output, UNKNOWN);
});

test("only a whole copy is restored, and another copy is another restore", () => {
  const at = project({ live: MIGRATIONS.length });
  deploy(at, { fault: "import-then:DELETE FROM users WHERE id = 'u-none'; DELETE FROM source_access" });
  spawnSync("sleep", ["1.1"]);
  deploy(at);
  const [unfinished, backup] = backups(at);
  const config = readFileSync(join(at.server, "wrangler.toml"), "utf8");
  askRestore(at, unfinished);
  const refused = deploy(at);
  assert.notEqual(refused.status, 0);
  assert.match(refused.output, /zumros-tv-backup-\S+ is not a finished copy; stopping/);
  assert.deepEqual(databases(at), [LIVE, unfinished, backup].sort());

  writeFileSync(join(at.server, "wrangler.toml"), config);
  spawnSync("sleep", ["1.1"]);
  const { into, damaged } = askRestore(at, backup).request;
  assert.equal(deploy(at).status, 0);
  const third = backups(at).at(-1);
  writeFileSync(join(at.server, "restore.json"), JSON.stringify({ from: unfinished === third ? backup : unfinished, into, damaged }));
  const other = deploy(at);
  assert.notEqual(other.status, 0);
  assert.match(other.output, /was not finished as a copy of/);
});

test("a restore from a name that is no copy, or that says too little, changes nothing", () => {
  const { at, broken } = damaged();
  const before = databases(at);
  assert.match(askRestore(at).output, /usage/);
  for (const names of [["Not A Name"], [LIVE], ["zumros-tv-backup-1", "zumros-tv-backup-1"]]) {
    const config = readFileSync(join(at.server, "wrangler.toml"), "utf8");
    assert.equal(askRestore(at, ...names).status, 1);
    assert.equal(readFileSync(join(at.server, "wrangler.toml"), "utf8"), config);
    assert.match(deploy(at).output, /restore\.json must name/);
  }
  askRestore(at, "zumros-tv-backup-20200101-000000-00000000");
  assert.match(deploy(at).output, /There is no copy called zumros-tv-backup-20200101-000000-00000000; stopping/);
  writeFileSync(join(at.server, "restore.json"), "{");
  assert.match(deploy(at).output, /restore\.json cannot be read; stopping/);
  assert.deepEqual(databases(at), before);
  assert.deepEqual(whole(at, LIVE), broken);
});
