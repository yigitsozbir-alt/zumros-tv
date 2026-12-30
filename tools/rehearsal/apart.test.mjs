// What a rehearsal on Cloudflare checks first: that it is apart from the live project. Run: node --test tools/rehearsal/apart.test.mjs
import assert from "node:assert/strict";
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

test("the two versions as they are in the repository name the live project, so renaming them is what sets them apart", () => {
  const folder = join(work, "as-it-is");
  cpSync(join(server, "wrangler.toml"), join(folder, "wrangler.toml"));
  cpSync(join(server, "scripts"), join(folder, "scripts"), { recursive: true });
  assert.deepEqual(foreign(folder, live, trial), [live]);
});
