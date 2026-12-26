// Tests for deploy.mjs against a stub wrangler that records every call. Run: npm run test:deploy
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, writeFileSync, chmodSync, existsSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const script = fileURLToPath(new URL("./deploy.mjs", import.meta.url));

const stubSource = `#!/usr/bin/env node
const fs = require("node:fs");
const args = process.argv.slice(2);
let stdin = "";
if (args[0] === "secret" && args[1] === "put") stdin = fs.readFileSync(0, "utf8");
fs.appendFileSync(process.env.STUB_LOG, JSON.stringify({ args, stdin }) + "\\n");
if (process.env.STUB_FAIL && args.join(" ").startsWith(process.env.STUB_FAIL)) process.exit(7);
if (args[0] === "secret" && args[1] === "list") {
  const names = (process.env.STUB_SECRETS || "").split(",").filter(Boolean);
  process.stdout.write(JSON.stringify(names.map((name) => ({ name, type: "secret_text" }))));
}
if (args[0] === "d1" && args[1] === "list") process.stdout.write(process.env.STUB_DATABASES);
`;

const FIRST_RUN = JSON.stringify([{ uuid: "0", name: "another" }]);
const DEPLOYED = JSON.stringify([{ uuid: "0", name: "another" }, { uuid: "1", name: "zumros-tv" }]);

function run({ secrets = "", fail, databases = FIRST_RUN } = {}) {
  const dir = mkdtempSync(join(tmpdir(), "deploy-test-"));
  const stub = join(dir, "wrangler.cjs");
  writeFileSync(stub, stubSource);
  chmodSync(stub, 0o755);
  const log = join(dir, "calls.jsonl");
  const env = { ...process.env, ZUMROS_WRANGLER: stub, STUB_LOG: log, STUB_SECRETS: secrets, STUB_DATABASES: databases };
  if (fail) env.STUB_FAIL = fail;
  else delete env.STUB_FAIL;
  const result = spawnSync(process.execPath, [script], { env, encoding: "utf8" });
  const calls = existsSync(log)
    ? readFileSync(log, "utf8").trim().split("\n").filter(Boolean).map((line) => JSON.parse(line))
    : [];
  return { status: result.status, output: result.stdout + result.stderr, calls };
}

const commands = (calls) => calls.map((call) => call.args.join(" "));

test("a first deploy creates both keys, then migrates", () => {
  const { status, calls } = run();
  assert.equal(status, 0);
  assert.deepEqual(commands(calls), [
    "d1 list --json",
    "deploy",
    "secret list --format json",
    "secret put PEPPER",
    "secret put SOURCE_KEY",
    "d1 migrations apply zumros-tv --remote",
  ]);
});

test("each generated key is base64 of 32 random bytes, and the two differ", () => {
  const { calls } = run();
  const values = calls.filter((call) => call.args[1] === "put").map((call) => call.stdin.trim());
  assert.equal(values.length, 2);
  for (const value of values) {
    assert.match(value, /^[A-Za-z0-9+/]{43}=$/);
    assert.equal(Buffer.from(value, "base64").length, 32);
  }
  assert.notEqual(values[0], values[1]);
});

test("a later deploy migrates before the new code runs, and never replaces a key", () => {
  const { status, calls } = run({ secrets: "PEPPER,SOURCE_KEY,BOOTSTRAP_TOKEN", databases: DEPLOYED });
  assert.equal(status, 0);
  assert.deepEqual(commands(calls), [
    "d1 list --json",
    "d1 migrations apply zumros-tv --remote",
    "deploy",
    "secret list --format json",
  ]);
});

test("a failed migration leaves the running code in place", () => {
  const { status, calls } = run({ databases: DEPLOYED, fail: "d1 migrations" });
  assert.notEqual(status, 0);
  assert.ok(!commands(calls).includes("deploy"));
});

test("an unreadable database list stops before anything changes", () => {
  for (const options of [{ databases: "not json" }, { fail: "d1 list" }]) {
    const { status, calls } = run(options);
    assert.notEqual(status, 0);
    assert.deepEqual(commands(calls), ["d1 list --json"]);
  }
});

test("only the missing key is created", () => {
  const { calls } = run({ secrets: "PEPPER" });
  assert.deepEqual(
    commands(calls).filter((command) => command.startsWith("secret put")),
    ["secret put SOURCE_KEY"],
  );
});

test("a generated key never reaches the output", () => {
  const { output, calls } = run();
  for (const call of calls.filter((c) => c.args[1] === "put")) {
    assert.ok(!output.includes(call.stdin.trim()));
  }
  assert.match(output, /PEPPER/);
});

test("a failed deploy stops before any key or migration", () => {
  const { status, calls } = run({ fail: "deploy" });
  assert.notEqual(status, 0);
  assert.deepEqual(commands(calls), ["d1 list --json", "deploy"]);
});

test("an unreadable secret list stops without creating keys", () => {
  const { status, calls } = run({ fail: "secret list" });
  assert.notEqual(status, 0);
  assert.ok(!commands(calls).some((command) => command.startsWith("secret put")));
});

test("a failed key write stops before the migration", () => {
  const { status, calls } = run({ fail: "secret put PEPPER" });
  assert.notEqual(status, 0);
  assert.ok(!commands(calls).some((command) => command.startsWith("d1 migrations")));
});

test("a deploy keeps the settings its owner made in the dashboard", () => {
  const config = readFileSync(fileURLToPath(new URL("../wrangler.toml", import.meta.url)), "utf8");
  assert.match(config.split("\n[")[0], /^keep_vars = true$/m);
});

test("a failed migration fails the deploy", () => {
  const { status } = run({ fail: "d1 migrations" });
  assert.notEqual(status, 0);
});
