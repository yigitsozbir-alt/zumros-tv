#!/usr/bin/env node
// Stands where wrangler would in a rehearsal, and plays the Cloudflare account: takes the commands
// deploy.mjs gives wrangler and carries them out on this machine with the real wrangler, D1's own
// engine and the real Worker in workerd. The account is the folder $ZUMROS_CLOUD. Nothing reaches
// Cloudflare. Not played: Time Travel, permissions, limits other than the number of databases, and
// Cloudflare's refusal to drop a deployed Durable Object class.
//
// With ZUMROS_CLOUD_REAL=1 the same commands go to Cloudflare, if they are about
// $ZUMROS_CLOUD_NAME or a name that begins with it; the live Worker and its database are refused.
// Of the account's other databases it says only how many there are (`room`).
import { spawn, spawnSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { appendFileSync, closeSync, existsSync, mkdirSync, openSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const cloud = process.env.ZUMROS_CLOUD;
const port = process.env.ZUMROS_CLOUD_PORT ?? "8796";
const refused = process.env.ZUMROS_CLOUD_REFUSES;
const trial = process.env.ZUMROS_CLOUD_NAME;
const real = fileURLToPath(new URL("../../server/node_modules/.bin/wrangler", import.meta.url));
const args = process.argv.slice(2);
const at = (name) => join(cloud, name);
const state = at(".wrangler/state");
const env = {
  ...process.env,
  WRANGLER_SEND_METRICS: "false",
  CLOUDFLARE_CF_FETCH_ENABLED: "false",
  // Loading wrangler takes most of the time of a call; Node keeps the compiled code.
  NODE_COMPILE_CACHE: at("compiled"),
};

const REFUSED = "Not the rehearsal's own; refused.";
const fail = (message) => {
  console.error(message);
  process.exit(1);
};
const databases = () => (existsSync(at("databases.json")) ? JSON.parse(readFileSync(at("databases.json"), "utf8")) : []);
function add(name) {
  if (databases().length >= 10) fail("You have reached the maximum number of databases for this account.");
  writeFileSync(at("databases.json"), JSON.stringify([...databases(), name]));
}

/** A command of the real wrangler on a local database; locally a database is known by its id. */
function local(command, name) {
  if (!databases().includes(name)) fail(`Couldn't find a D1 database with the name '${name}'`);
  const d1 = databases().map((each, i) => ({
    binding: `DB${i}`,
    database_name: each,
    database_id: each,
    migrations_dir: join(process.cwd(), "migrations"),
  }));
  writeFileSync(at("wrangler.json"), JSON.stringify({ name: "cloud", compatibility_date: "2026-12-01", d1_databases: d1 }));
  const here = command.map((arg) => (arg === "--remote" ? "--local" : arg));
  const result = spawnSync(real, [...here, "--config", at("wrangler.json")], { env, encoding: "utf8", maxBuffer: 1 << 30, stdio: ["ignore", "pipe", "pipe"] });
  process.stdout.write(result.stdout);
  if (result.status !== 0) fail(result.stderr);
}

function stop() {
  if (!existsSync(at("worker.pid"))) return;
  try {
    process.kill(-Number(readFileSync(at("worker.pid"), "utf8")));
  } catch {
    // It had already ended.
  }
  rmSync(at("worker.pid"));
  for (let i = 0; i < 100 && answers(); i++) spawnSync("sleep", ["0.1"]);
}

const answers = () =>
  spawnSync("curl", ["-fsS", "-o", "/dev/null", "--max-time", "2", "--noproxy", "*", `http://127.0.0.1:${port}/api/v1/health`], { stdio: "ignore" }).status === 0;

const pause = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/** Runs the Worker of `server` until the next deploy, as Cloudflare would. */
async function start(server) {
  stop();
  const text = readFileSync(join(server, "wrangler.toml"), "utf8");
  const config = join(server, "wrangler.rehearsal.toml");
  writeFileSync(config, text.replace(/^database_name = "(.+)"$/m, '$&\ndatabase_id = "$1"'));
  writeFileSync(at("worker.dir"), server);
  writeFileSync(at("address"), `http://127.0.0.1:${port}`);
  // Two that start at the same moment can pick the same internal port; the one that lost it ends.
  for (let attempt = 1; attempt <= 4; attempt++) {
    const log = openSync(at("worker.log"), "a");
    const worker = spawn(
      real,
      ["dev", "--local", "--config", config, "--ip", "127.0.0.1", "--port", port, "--persist-to", state, "--env-file", at("secrets.env"), "--show-interactive-dev-session=false"],
      { cwd: server, env, detached: true, stdio: ["ignore", log, log] },
    );
    closeSync(log);
    writeFileSync(at("worker.pid"), String(worker.pid));
    let ended = false;
    worker.on("exit", () => (ended = true));
    for (let i = 0; i < 200 && !ended; i++) {
      if (answers()) return worker.unref();
      await pause(300);
    }
    stop();
  }
  fail(`The Worker did not start; see ${at("worker.log")}`);
}

mkdirSync(state, { recursive: true });
if (!existsSync(at("secrets.env"))) {
  // The one secret the owner sets by hand.
  writeFileSync(at("secrets.env"), `BOOTSTRAP_TOKEN=${randomBytes(24).toString("base64url")}\n`, { mode: 0o600 });
}

const [group, action, name] = args;
const option = (name) => (args.includes(name) ? args[args.indexOf(name) + 1] : undefined);

/** The names a command is about: a database, or a Worker and the database it gets. */
function names() {
  if (group === "room" || (group === "d1" && action === "list")) return [];
  if (group === "d1") return [["migrations", "time-travel"].includes(action) ? args[3] : name];
  const text = readFileSync(option("--config") ?? "wrangler.toml", "utf8");
  const worker = /^name = "(.+)"$/m.exec(text)?.[1];
  return text.includes("d1_databases") ? [worker, /^database_name = "(.+)"$/m.exec(text)?.[1]] : [worker];
}
const ours = (each) => each === trial || each?.startsWith(`${trial}-`);

/** Every command, for the rehearsal's own report: what it was about, never what it said. */
let again = 0;
if (group !== "stop") {
  const began = Date.now();
  const what = args.slice(0, group === "d1" || group === "secret" ? 2 : 1).join(" ");
  process.on("exit", (status) => appendFileSync(at("commands"), `${JSON.stringify({ what, names: names(), status, again, ms: Date.now() - began })}\n`));
}

/** Half of what a copy is to be filled with, as if the upload had broken off. */
function cutLoad() {
  const file = option("--file");
  if (!process.env.ZUMROS_CLOUD_CUTS_LOADS || !file) return;
  const text = readFileSync(file, "utf8");
  writeFileSync(file, text.slice(0, text.lastIndexOf(";\n", text.length / 2) + 2));
}

/** Whether a command only asks, so that giving it twice changes nothing. */
function asksOnly([group, action, what, ...rest]) {
  if (["d1 list", "secret list"].includes(`${group} ${action}`) || `${group} ${action} ${what}` === "d1 time-travel info") return true;
  if (`${group} ${action}` !== "d1 execute" || !rest.includes("--command")) return false;
  return rest[rest.indexOf("--command") + 1].split(";").every((sql) => /^\s*(SELECT|PRAGMA (table_info|foreign_key_check|quick_check))\b/.test(sql));
}
/** What the real wrangler answers. A rehearsal is some 240 commands: a lost answer to a question must not end it. */
function given(command, stdio) {
  for (;;) {
    const result = spawnSync(real, command, { env, encoding: "utf8", maxBuffer: 1 << 30, stdio });
    if (result.status === 0) return result.stdout;
    if (again === 2 || !asksOnly(command)) {
      // Where wrangler was asked for JSON, it gives its reason there too.
      process.stdout.write(result.stdout);
      fail(`wrangler ${command.slice(0, command[0] === "deploy" ? 1 : 2).join(" ")} failed.`);
    }
    again++;
    console.error(`No answer to wrangler ${command.slice(0, 2).join(" ")}; asking again.`);
    spawnSync("sleep", [process.env.ZUMROS_CLOUD_WAITS ?? "5"]);
  }
}
const everyDatabase = () => JSON.parse(given(["d1", "list", "--json"], ["ignore", "pipe", "inherit"]));

/** Gives the command to Cloudflare, once it is certain that it is about the rehearsal's own. */
function forward() {
  // Cloudflare's build deploys to its own project's Worker, whatever name wrangler.toml holds.
  const project = process.env.WRANGLER_CI_OVERRIDE_NAME ?? trial;
  const text = readFileSync(option("--config") ?? "wrangler.toml", "utf8");
  // Another Worker, or a way to it from one of the account's domains.
  const elsewhere = args.some((arg) => /^(-e|--(env|name|routes?|domains?))(=|$)/.test(arg)) || /^\s*(\[+\s*)?["']?(routes?|custom_domain)\b/m.test(text);
  const allowed = ["d1", "deploy", "secret", "room"].includes(group) && trial?.endsWith("-prova") && project === trial;
  if (!allowed || elsewhere || !names().every(ours)) fail(REFUSED);
  // With an id in it, a configuration's own name for the database counts for nothing.
  const id = /^database_id = "(.+)"$/m.exec(text)?.[1];
  if (id && group !== "d1" && !ours(everyDatabase().find((each) => each.uuid === id)?.name)) fail(REFUSED);

  if (group === "room") return console.log(everyDatabase().length);
  if (group === "d1" && action === "list") return console.log(JSON.stringify(everyDatabase().filter((each) => ours(each.name))));
  cutLoad();
  const said = given(args, ["inherit", "pipe", "inherit"]);
  if (group === "deploy") writeFileSync(at("address"), /https:\/\/[\w.-]+\.workers\.dev/.exec(said)?.[0] ?? "");
  process.stdout.write(said);
}

if (refused && args.join(" ").startsWith(refused)) fail("The rehearsal refuses this step.");
if (process.env.ZUMROS_CLOUD_REAL === "1") group === "stop" || forward();
else if (group === "room") console.log(databases().length);
else if (group === "d1" && action === "list") console.log(JSON.stringify(databases().map((each) => ({ uuid: each, name: each }))));
else if (group === "d1" && action === "create") databases().includes(name) ? fail("A database with that name already exists") : add(name);
else if (group === "d1" && action === "delete") writeFileSync(at("databases.json"), JSON.stringify(databases().filter((each) => each !== name)));
else if (group === "d1" && action === "time-travel") console.log(JSON.stringify({ bookmark: "none-in-a-rehearsal" }));
else if (group === "d1" && action === "migrations") local(args, args[3]);
else if (group === "d1") {
  cutLoad();
  local(args, name);
} else if (group === "deploy") {
  const config = readFileSync(option("--config") ?? "wrangler.toml", "utf8");
  const wanted = /^database_name = "(.+)"$/m.exec(config)[1];
  if (!/^database_id = /m.test(config)) {
    // As wrangler does: it looks up the database that the Worker has now, and makes one it does not find.
    const bound = existsSync(at("bound")) ? readFileSync(at("bound"), "utf8") : wanted;
    if (existsSync(at("bound")) && !databases().includes(bound)) fail(`The database ${bound} could not be found [code: 7404]`);
    if (!databases().includes(wanted)) add(wanted);
  }
  writeFileSync(at("bound"), wanted);
  await start(process.cwd());
} else if (group === "secret" && action === "list") {
  const names = readFileSync(at("secrets.env"), "utf8").split("\n").filter(Boolean).map((line) => line.split("=")[0]);
  console.log(JSON.stringify(names.map((each) => ({ name: each, type: "secret_text" }))));
} else if (group === "secret" && action === "put") {
  const others = readFileSync(at("secrets.env"), "utf8").split("\n").filter((line) => line && !line.startsWith(`${name}=`));
  writeFileSync(at("secrets.env"), `${[...others, `${name}=${readFileSync(0, "utf8").trim()}`].join("\n")}\n`);
  await start(readFileSync(at("worker.dir"), "utf8"));
} else if (group === "stop") stop();
else fail(`The rehearsal does not know: ${args.join(" ")}`);
