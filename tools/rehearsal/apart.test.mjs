// What a rehearsal on Cloudflare checks first: that it is apart from the live project. Run: node --test tools/rehearsal/apart.test.mjs
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { cpSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, test } from "node:test";
import { fileURLToPath } from "node:url";
import { foreign, renamed, tryLock } from "./apart.mjs";

const shim = fileURLToPath(new URL("./wrangler.mjs", import.meta.url));
const server = fileURLToPath(new URL("../../server", import.meta.url));
const toml = readFileSync(join(server, "wrangler.toml"), "utf8");
const live = /^name = "(.+)"$/m.exec(toml)[1];
const trial = `${live}-prova`;
const work = mkdtempSync(join(tmpdir(), "zumros-apart-"));
after(() => rmSync(work, { recursive: true, force: true }));

const env = { PATH: process.env.PATH, HOME: work };
const lock = (name, path, more = {}) => tryLock(path, join(work, name), { live, trial, toml, env: { ...env, ...more } });

/** The guard with one of its rules taken out. */
function without(name, rule, instead) {
  const text = readFileSync(shim, "utf8");
  assert.equal(text.split(rule).length, 2, rule);
  const path = join(work, `${name}.mjs`);
  writeFileSync(path, text.replace(rule, instead));
  return path;
}

test("the guard refuses everything about the live project, and lets the rehearsal's own through", () => {
  const { tried, past, reached, own } = lock("whole", shim);
  assert.ok(tried > 30, String(tried));
  assert.deepEqual(past, []);
  assert.deepEqual(reached, []);
  assert.equal(own, true);
});

test("a guard that lets something about the live project through is noticed", () => {
  const names = lock("names", without("names", "|| !names().every(ours)", ""));
  assert.ok(names.past.some((each) => each.startsWith(`d1 delete ${live} `)), names.past.join("\n"));
  assert.ok(names.reached.some((each) => each.startsWith(`d1 delete ${live} `)));
  assert.ok(names.past.includes("secret put PEPPER"));
  const reach = lock("reach", without("reach", "|| elsewhere ", ""));
  assert.deepEqual(reach.past, [`deploy --name ${live}`, "deploy --route tv.example.com/*", "deploy"]);
});

test("a command that fails for some other reason was not refused", () => {
  const { tried, past, reached } = lock("other", without("other", "Not the rehearsal's own; refused.", "Something went wrong."));
  assert.equal(past.length, tried);
  assert.deepEqual(reached, []);
});

test("a guard that refuses the rehearsal's own as well is noticed", () => {
  assert.equal(lock("project", shim, { WRANGLER_CI_OVERRIDE_NAME: live }).own, false);
});

test("a name, an id or a domain that is not the rehearsal's is found in what a deploy goes by", () => {
  const settings = (name, text, script = "") => {
    const folder = join(work, name);
    mkdirSync(join(folder, "scripts"), { recursive: true });
    writeFileSync(join(folder, "wrangler.toml"), text);
    writeFileSync(join(folder, "scripts/deploy.mjs"), script);
    return foreign(folder, live, trial);
  };
  const own = renamed(toml, trial, trial);
  assert.deepEqual(settings("own", own), []);
  assert.deepEqual(settings("restored", renamed(toml, trial, `${trial}-restored-20261230-000000`)), []);
  assert.deepEqual(settings("live", toml), [live]);
  assert.deepEqual(settings("database", renamed(toml, trial, `${live}-restored-20261230-000000`)), [`${live}-restored-20261230-000000`]);
  assert.deepEqual(settings("other", renamed(toml, "somebody", trial)), ["somebody"]);
  assert.deepEqual(settings("longer", renamed(toml, trial, `${trial}x`)), [`${trial}x`]);
  assert.deepEqual(settings("none", own.replace(/^database_name = .*$/m, "")), ["no name"]);
  assert.deepEqual(settings("script", own, `step(["d1", "migrations", "apply", "${live}", "--remote"]);`), [live]);
  assert.deepEqual(settings("id", own.replace(/^database_name = .*$/m, '$&\ndatabase_id = "1"')), ['database_id = "1"']);
  assert.deepEqual(settings("domain", `${own}\n[[routes]]\npattern = "tv.example.com"\n`), ["[[routes]]"]);
});

const own = fileURLToPath(new URL("./cloudflare", import.meta.url));

test("the folder of the rehearsal's project in the dashboard names its Worker, and nothing it could reach", () => {
  const lines = readFileSync(join(own, "wrangler.toml"), "utf8").split("\n").filter((line) => line.trim() && !line.startsWith("#"));
  assert.deepEqual(lines, [`name = "${trial}"`, 'compatibility_date = "2026-12-01"']);
});

test("the commands Cloudflare fills in by itself find nothing to deploy in that folder", () => {
  const folder = join(work, "own");
  cpSync(own, folder, { recursive: true });
  // Nothing listens there: whatever is asked of an account ends as an error of its own.
  const account = { CLOUDFLARE_API_BASE_URL: "http://127.0.0.1:9/client/v4", CLOUDFLARE_API_TOKEN: "made-up", CLOUDFLARE_ACCOUNT_ID: "0".repeat(32) };
  for (const [args, said] of [[["deploy"], /Missing entry-point/], [["versions", "upload"], /Missing entry-point/]]) {
    const { status, stdout, stderr } = spawnSync(join(server, "node_modules/.bin/wrangler"), args, {
      cwd: folder,
      encoding: "utf8",
      env: { ...env, ...account, CI: "1", WRANGLER_SEND_METRICS: "false", WRANGLER_CI_OVERRIDE_NAME: trial },
    });
    assert.notEqual(status, 0);
    assert.match(stdout + stderr, said, args.join(" "));
  }
});

test("its deploy command installs what the server needs and begins the rehearsal, wherever it is started", () => {
  const bin = join(work, "bin");
  mkdirSync(bin);
  for (const name of ["npm", "node"]) writeFileSync(join(bin, name), `#!/bin/sh\necho "${name} $* in $(pwd -P)"\n`, { mode: 0o755 });
  for (const cwd of [own, work]) {
    const { status, stdout, stderr } = spawnSync("bash", [join(own, "start.sh")], { cwd, encoding: "utf8", env: { ...env, PATH: `${bin}:${env.PATH}` } });
    assert.equal(status, 0, stderr);
    const at = server.replace(/\/$/, "");
    assert.deepEqual(stdout.trim().split("\n"), [`npm ci in ${at}`, `node ../tools/rehearsal/rehearse.mjs --cloudflare in ${at}`]);
  }
  writeFileSync(join(bin, "npm"), "#!/bin/sh\nexit 1\n", { mode: 0o755 });
  const { status, stdout } = spawnSync("bash", [join(own, "start.sh")], { cwd: own, encoding: "utf8", env: { ...env, PATH: `${bin}:${env.PATH}` } });
  assert.deepEqual([status, stdout], [1, ""], "nothing begins after an install that failed");
});

test("the two versions as they are in the repository name the live project, so renaming them is what sets them apart", () => {
  const folder = join(work, "as-it-is");
  cpSync(join(server, "wrangler.toml"), join(folder, "wrangler.toml"));
  cpSync(join(server, "scripts"), join(folder, "scripts"), { recursive: true });
  assert.deepEqual(foreign(folder, live, trial), [live]);
});
