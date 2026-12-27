// A rehearsal on Cloudflare may touch only what it made itself. Run: node --test tools/rehearsal/guard.test.mjs
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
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

/** No credentials: a command that gets past the guard ends at wrangler's own refusal. */
function command(args, { name = trial, toml = config, project } = {}) {
  writeFileSync(join(folder, "wrangler.toml"), toml);
  const env = { PATH: process.env.PATH, HOME: folder, CI: "1", ZUMROS_CLOUD: folder, ZUMROS_CLOUD_REAL: "1", ZUMROS_CLOUD_NAME: name };
  if (project !== undefined) env.WRANGLER_CI_OVERRIDE_NAME = project;
  const { status, stdout, stderr } = spawnSync(shim, args, { cwd: folder, env, encoding: "utf8", input: "" });
  return { status, output: stdout + stderr };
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

test("every command about the live database, a copy of it, or none is refused", () => {
  for (const database of [live, `${live}-backup-20261227-071510-45912beb`, `${live}-restored-20261227-071510`, `${trial}x`, ""]) {
    for (const args of about(database)) assert.match(command(args).output, REFUSED, args.join(" "));
  }
});

test("a deploy or a key for the live Worker, or on the live database, is refused", () => {
  for (const [worker, database] of [[live, live], [trial, live], [live, trial]]) {
    for (const args of [["deploy"], ["secret", "put", "PEPPER"], ["secret", "list", "--format", "json"]]) {
      assert.match(command(args, { toml: renamed(worker, database) }).output, REFUSED, `${args.join(" ")} of ${worker} on ${database}`);
    }
  }
});

test("a deploy is judged by the configuration it names, and by the database whose id is in it", () => {
  const other = join(folder, "other.toml");
  const deploy = () => command(["deploy", "--config", other], { toml: renamed(trial, trial) }).output;
  writeFileSync(other, renamed(live, live));
  assert.match(deploy(), REFUSED);
  // Without credentials the account cannot say whose id it is.
  writeFileSync(other, renamed(trial, trial).replace(/^database_name = .*$/m, '$&\ndatabase_id = "11111111-1111-4111-8111-111111111111"'));
  assert.match(deploy(), REFUSED);
  writeFileSync(other, renamed(trial, trial));
  assert.doesNotMatch(deploy(), REFUSED);
});

test("a rehearsal named like the live Worker is refused, and so is anything else wrangler can do", () => {
  assert.match(command(["d1", "delete", live, "-y"], { name: live }).output, REFUSED);
  assert.match(command(["d1", "delete", live, "-y"], { name: "" }).output, REFUSED);
  for (const args of [["delete"], ["rollback"], ["r2", "bucket", "list"]]) assert.match(command(args).output, REFUSED);
});

test("set up on the live project by mistake, nothing runs: its build deploys to that project's Worker", () => {
  const toml = renamed(trial, trial);
  for (const args of [["deploy"], ["secret", "put", "PEPPER"], ["d1", "list", "--json"], ...about(trial)]) {
    assert.match(command(args, { toml, project: live }).output, REFUSED, args.join(" "));
    assert.doesNotMatch(command(args, { toml, project: trial }).output, REFUSED, args.join(" "));
  }
});

test("its own names get past the guard", () => {
  const { status, output } = command(["d1", "delete", `${trial}-backup-1`, "-y"]);
  assert.doesNotMatch(output, REFUSED);
  assert.notEqual(status, 0);
  assert.match(output, /CLOUDFLARE_API_TOKEN|not logged in|login/i);
});
