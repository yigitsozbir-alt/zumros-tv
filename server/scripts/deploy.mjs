// Copies the database, applies the D1 migrations, deploys the Worker, and creates PEPPER and
// SOURCE_KEY once. Run by Cloudflare's Git build (docs/deployment.md §4). Whatever fails before
// the migrations leaves the running version and its database as they were.
// The keys are generated here and written straight to Cloudflare; they are never printed. An
// existing key is never replaced: a new PEPPER breaks every password and a new SOURCE_KEY makes
// every stored source unreadable.
import { spawnSync } from "node:child_process";
import { createHash, randomBytes } from "node:crypto";
import { mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { Stop, copyDatabase, describe, lacking, mark, marks, remote, schemaOf, tryMigrations } from "./copy.mjs";
import { finishRestore, isFinished, readRequest } from "./restore.mjs";

const server = fileURLToPath(new URL("..", import.meta.url));
const command = process.env.ZUMROS_WRANGLER ?? join(server, "node_modules/.bin/wrangler");
const GENERATED_KEYS = ["PEPPER", "SOURCE_KEY"];

/** `quiet` keeps wrangler's output, which can hold the data, out of the log. */
function wrangler(args, { input, quiet = false } = {}) {
  const result = spawnSync(command, args, {
    cwd: server,
    input,
    encoding: "utf8",
    maxBuffer: 1024 * 1024 * 1024,
    stdio: [input === undefined ? "inherit" : "pipe", quiet ? "pipe" : "inherit", "inherit"],
  });
  if (result.status !== 0) {
    const said = args.slice(0, 3).filter((arg, i) => !arg.startsWith("-") && (i < 2 || args[0] === "d1"));
    throw new Stop(`wrangler ${said.join(" ")} failed${reason(result.stdout)}; stopping.`);
  }
  return result.stdout;
}

/** With --json wrangler says why where the answer would be. Its addresses hold the account's number. */
function reason(text) {
  try {
    const { text: what, notes = [] } = JSON.parse(text).error;
    return `: ${[what, ...notes.map((note) => note.text)].join(" ").replace(/\/accounts\/\w+/g, "/accounts/…").replace(/\s+/g, " ")}`;
  } catch {
    return "";
  }
}

function parsed(args, what) {
  const text = wrangler(args, { quiet: true });
  try {
    return JSON.parse(text);
  } catch {
    throw new Stop(`Could not read ${what}; stopping.`);
  }
}

const d1 = {
  list: () => parsed(["d1", "list", "--json"], "the account's database names"),
  // The two people who use it are in Turkey; a copy may become the live database.
  create: (name) => wrangler(["d1", "create", name, "--location", "eeur"], { quiet: true }),
  load: (name, file) => wrangler(["d1", "execute", name, "--remote", "--yes", "--file", file], { quiet: true }),
  ask: (name, statements) =>
    parsed(["d1", "execute", name, "--remote", "--json", "--command", statements.join("; ")], name).map(
      (answer) => answer.results,
    ),
};

function settings() {
  const top = readFileSync(join(server, "wrangler.toml"), "utf8");
  const worker = /^name = "([\w-]+)"$/m.exec(top)?.[1];
  const database = /^database_name = "([\w-]+)"$/m.exec(top)?.[1];
  if (!worker || !database) throw new Stop("wrangler.toml names no Worker or no database; stopping.");
  // In Cloudflare's build wrangler deploys to the project's own Worker, whatever name stands here:
  // another project's build would put its Worker on this database.
  const project = process.env.WRANGLER_CI_OVERRIDE_NAME || worker;
  if (project !== worker) {
    throw new Stop(`This build belongs to the project ${project}, but wrangler.toml is the one of ${worker}; stopping. Nothing was touched.`);
  }
  return { worker, database };
}

/** Short, and different whenever the server's code, its migrations or its settings are. */
function codeVersion() {
  const hash = createHash("sha256");
  const files = ["src", "migrations"].flatMap((folder) =>
    readdirSync(join(server, folder), { recursive: true, withFileTypes: true })
      .filter((entry) => entry.isFile())
      .map((entry) => join(entry.parentPath, entry.name)),
  );
  for (const file of [...files, join(server, "wrangler.toml")].sort()) {
    hash.update(file.slice(server.length)).update("\0").update(readFileSync(file)).update("\0");
  }
  return hash.digest("hex").slice(0, 8);
}

const migrations = () =>
  readdirSync(join(server, "migrations"))
    .filter((name) => name.endsWith(".sql"))
    .sort()
    .map((name) => ({ name, sql: readFileSync(join(server, "migrations", name), "utf8") }));

function waitingMigrations(database, schema) {
  const migrated = schema.some(({ of }) => of === "table d1_migrations");
  const applied = migrated ? d1.ask(database, ["SELECT name FROM d1_migrations"])[0].map((row) => row.name) : [];
  return migrations().filter(({ name }) => !applied.includes(name));
}

const copies = (names, worker) => names.filter((name) => new RegExp(`^${worker}-backup-\\d{8}-\\d{6}-[0-9a-f]{8}$`).test(name)).sort();
const has = (name, what) => marks(d1, name).includes(`${what}:${name}`);

/** The copy made before this deploy, or null when nothing asks for one. */
function backUp({ worker, database }, names, waiting, file) {
  const older = copies(names, worker);
  const code = codeVersion();
  const last = older.at(-1);
  if (waiting.length === 0 && process.env.ZUMROS_BACKUP !== "1" && last?.endsWith(code) && has(last, "deployed")) {
    console.log(`The server's code has not changed since ${last}; no new copy.`);
    return null;
  }
  // Said first: without room for another copy, the owner has to choose which of them to delete.
  if (older.length > 0) {
    console.log(`Older copies: ${older.map((name) => (has(name, "copied") ? name : `${name} (not finished; it can be deleted)`)).join(", ")}.`);
  }
  const stamp = new Date().toISOString().replace(/[-:]/g, "").replace("T", "-").slice(0, 15);
  const name = `${worker}-backup-${stamp}-${code}`;
  const { held, local } = copyDatabase(d1, database, name, file);
  mark(d1, name, `copied:${name}`);
  console.log(`${name} holds a whole copy of ${database}: ${describe(held)}.`);
  return { name, local };
}

/** Migrates a database whose data the migrations have already run on, in memory. */
function migrate(database, waiting, local) {
  tryMigrations(local, waiting);
  console.log(`Tried on the copy without an error: ${waiting.map((migration) => migration.name).join(", ")}.`);
  const { bookmark } = parsed(["d1", "time-travel", "info", database, "--json"], "the database's Time Travel bookmark");
  console.log(`Time Travel bookmark of ${database} before the migrations: ${bookmark}`);
  wrangler(["d1", "migrations", "apply", database, "--remote"]);
}

/** Stops unless the database has every table and index that the new code expects. */
function checkSchema(database, copy) {
  const found = lacking(migrations(), schemaOf(remote(d1, database)));
  if (found.length > 0) {
    throw new Stop(`${database} is not as the migrations make it: ${found.join("; ")}. The new code is not deployed.${copy ? ` The data from before is in ${copy}.` : ""}`);
  }
}

/** Whether the database is there now, and the name of the copy that was made of it, if one was. */
function prepareDatabase(names, { worker, database }, dir) {
  const request = readRequest(server);
  if (request && request.into !== database) {
    throw new Stop(`restore.json makes ${request.into}, but wrangler.toml names ${database}; stopping.`);
  }
  if (!names.includes(database)) {
    if (!request) {
      const ours = names.filter((name) => name === worker || name.startsWith(`${worker}-`));
      if (ours.length === 0) return { exists: false };
      // Wrangler would make an empty database of that name, and the app would open without its accounts.
      throw new Stop(`There is no database called ${database}, but this account has ${ours.join(", ")}; stopping.`);
    }
    if (!names.includes(request.from)) throw new Stop(`There is no copy called ${request.from}; stopping.`);
    if (!has(request.from, "copied")) throw new Stop(`${request.from} is not a finished copy; stopping. Name another one.`);
    const { held, local } = copyDatabase(d1, request.from, database, join(dir, "copy.sql"));
    console.log(`${database} holds a whole copy of ${request.from}: ${describe(held)}.`);
    finishRestore(d1, request, names);
    const waiting = waitingMigrations(database, held.schema);
    if (waiting.length > 0) migrate(database, waiting, local);
    checkSchema(database, request.from);
    return { exists: true };
  }

  const schema = schemaOf(remote(d1, database));
  if (request && !isFinished(d1, request)) {
    throw new Stop(`${database} was not finished as a copy of ${request.from}; stopping. Ask again: node scripts/restore.mjs ${[request.from, request.damaged].filter(Boolean).join(" ")}`);
  }
  const older = copies(names, worker);
  if (schema.length === 0 && older.length > 0) {
    throw new Stop(`${database} holds no table, but there are copies of it: ${older.join(", ")}; stopping. Restore one (docs/operations.md §5).`);
  }
  const waiting = waitingMigrations(database, schema);
  // An empty database is the first deploy's, stopped before its migrations: there is nothing to copy.
  const copy = schema.length === 0 ? null : backUp({ worker, database }, names, waiting, join(dir, "copy.sql"));
  // The new code reads the new columns from its first request, so the schema goes first.
  // Migrations only add to it, so the running code keeps working in between.
  if (copy !== null && waiting.length > 0) migrate(database, waiting, copy.local);
  else if (waiting.length > 0) wrangler(["d1", "migrations", "apply", database, "--remote"]);
  checkSchema(database, copy?.name);
  return { exists: true, copy: copy?.name };
}

/** Deploys the code, bound to this very database. */
function deployWorker(database) {
  const id = d1.list().find((each) => each.name === database)?.uuid;
  if (!id) throw new Stop(`${database} is not in the account's list; stopping.`);
  // Without the id wrangler first looks up the database that the Worker has now, and gets no
  // further when that one is gone; and it would make an empty one for a name it does not find.
  const config = "wrangler.deploy.toml";
  const settings = readFileSync(join(server, "wrangler.toml"), "utf8");
  writeFileSync(join(server, config), settings.replace(/^database_name = .*$/m, `$&\ndatabase_id = "${id}"`));
  try {
    wrangler(["deploy", "--config", config]);
  } finally {
    rmSync(join(server, config));
  }
}

function main(dir) {
  const { worker, database } = settings();
  const { exists, copy } = prepareDatabase(d1.list().map((each) => each.name), { worker, database }, dir);

  if (exists) deployWorker(database);
  // The first deploy of all: wrangler makes the database too (automatic provisioning).
  else wrangler(["deploy"]);

  const existing = new Set(
    parsed(["secret", "list", "--format", "json"], "the Worker's secret names").map((secret) => secret.name),
  );
  for (const name of GENERATED_KEYS) {
    if (existing.has(name)) {
      console.log(`${name}: already set, kept.`);
      continue;
    }
    wrangler(["secret", "put", name], { input: randomBytes(32).toString("base64") });
    console.log(`${name}: created.`);
  }

  if (!exists) wrangler(["d1", "migrations", "apply", database, "--remote"]);
  // Only now is it certain that the data of the version before is in the copy.
  if (copy) mark(d1, copy, `deployed:${copy}`);
}

// The export lies here in clear while the script runs; the folder is this user's alone.
const dir = mkdtempSync(join(tmpdir(), "zumros-deploy-"));
try {
  main(dir);
} catch (error) {
  if (!(error instanceof Stop)) throw error;
  console.error(error.message);
  process.exitCode = 1;
} finally {
  rmSync(dir, { recursive: true });
}
