#!/usr/bin/env node
// Stands where wrangler would in a rehearsal, and plays the Cloudflare account: takes the commands
// deploy.mjs gives wrangler and carries them out on this machine with the real wrangler, D1's own
// engine and the real Worker in workerd. The account is the folder $ZUMROS_CLOUD. Nothing reaches
// Cloudflare. Not played: Time Travel, permissions, limits other than the number of databases, and
// Cloudflare's refusal to drop a deployed Durable Object class.
//
// With ZUMROS_CLOUD_REAL=1 the same commands go to Cloudflare, if they are about
// $ZUMROS_CLOUD_NAME or a name that begins with it; the live Worker and its database are refused.
import { spawn, spawnSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { closeSync, existsSync, mkdirSync, openSync, readFileSync, rmSync, writeFileSync } from "node:fs";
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

const option = (name) => (args.includes(name) ? args[args.indexOf(name) + 1] : undefined);

/** Half of what a copy is to be filled with, as if the upload had broken off. */
function cutLoad() {
  const file = option("--file");
  if (!process.env.ZUMROS_CLOUD_CUTS_LOADS || !file) return;
  const text = readFileSync(file, "utf8");
  writeFileSync(file, text.slice(0, text.lastIndexOf(";\n", text.length / 2) + 2));
}

/** What Cloudflare calls the database with this id: with an id in it, a configuration's own name for it counts for nothing. */
function nameOf(id) {
  const list = spawnSync(real, ["d1", "list", "--json"], { env, encoding: "utf8", maxBuffer: 1 << 30, stdio: ["ignore", "pipe", "ignore"] });
  if (list.status !== 0) return undefined;
  return JSON.parse(list.stdout).find((each) => each.uuid === id)?.name;
}

/** Gives the command to Cloudflare, once it is certain that it is about the rehearsal's own. */
function forward() {
  const ours = (each) => each === trial || each?.startsWith(`${trial}-`);
  // Cloudflare's build deploys to its own project's Worker, whatever name wrangler.toml holds.
  const project = process.env.WRANGLER_CI_OVERRIDE_NAME ?? trial;
  const text = readFileSync(option("--config") ?? "wrangler.toml", "utf8");
  const id = /^database_id = "(.+)"$/m.exec(text)?.[1];
  const about =
    group === "d1"
      ? action === "list" ? [] : [["migrations", "time-travel"].includes(action) ? args[3] : name]
      : [/^name = "(.+)"$/m.exec(text)?.[1], /^database_name = "(.+)"$/m.exec(text)?.[1]];
  if (!trial?.endsWith("-prova") || project !== trial || !["d1", "deploy", "secret"].includes(group) || !about.every(ours) || (id && !ours(nameOf(id)))) {
    fail("Not the rehearsal's own; refused.");
  }
  cutLoad();
  const result = spawnSync(real, args, { env, encoding: "utf8", maxBuffer: 1 << 30, stdio: ["inherit", "pipe", "inherit"] });
  if (result.status !== 0) fail(`wrangler ${group} ${action ?? ""} failed.`);
  if (group === "d1" && action === "list") return console.log(JSON.stringify(JSON.parse(result.stdout).filter((each) => ours(each.name))));
  if (group === "deploy") writeFileSync(at("address"), /https:\/\/[\w.-]+\.workers\.dev/.exec(result.stdout)?.[0] ?? "");
  process.stdout.write(result.stdout);
}

const [group, action, name] = args;
if (refused && args.join(" ").startsWith(refused)) fail("The rehearsal refuses this step.");
if (process.env.ZUMROS_CLOUD_REAL === "1") group === "stop" || forward();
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
