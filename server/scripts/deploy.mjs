// Copies the database, applies the D1 migrations, deploys the Worker, and creates PEPPER and
// SOURCE_KEY once. Run by Cloudflare's Git build (docs/deployment.md §4). Whatever fails before
// the migrations leaves the running version and its database as they were.
// The keys are generated here and written straight to Cloudflare; they are never printed. An
// existing key is never replaced: a new PEPPER breaks every password and a new SOURCE_KEY makes
// every stored source unreadable.
import { spawnSync } from "node:child_process";
import { createHash, randomBytes } from "node:crypto";
import { mkdtempSync, readFileSync, readdirSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { Stop, copyDatabase, describe, remote, schemaDifferences, schemaOf, tryMigrations } from "./copy.mjs";
import { finishRestore, isFinished, readRequest } from "./restore.mjs";

const server = fileURLToPath(new URL("..", import.meta.url));
const command = process.env.ZUMROS_WRANGLER ?? join(server, "node_modules/.bin/wrangler");
const GENERATED_KEYS = ["PEPPER", "SOURCE_KEY"];

/** `quiet` keeps wrangler's output out of the log: an export's holds an address that opens all of it. */
function wrangler(args, { input, quiet = false } = {}) {
  const result = spawnSync(command, args, {
    cwd: server,
    input,
    encoding: "utf8",
    maxBuffer: 1024 * 1024 * 1024,
    stdio: [input === undefined ? "inherit" : "pipe", quiet ? "pipe" : "inherit", "inherit"],
  });
  if (result.status !== 0) throw new Stop(`wrangler ${args.slice(0, 2).join(" ")} failed; stopping.`);
  return result.stdout;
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
  names: () => parsed(["d1", "list", "--json"], "the account's database names").map((database) => database.name),
  // The two people who use it are in Turkey; a copy may become the live database.
  create: (name) => wrangler(["d1", "create", name, "--location", "eeur"], { quiet: true }),
  save: (name, file) => wrangler(["d1", "export", name, "--remote", "--output", file], { quiet: true }),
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

function waitingMigrations(database, schema) {
  const migrated = schema.some(({ of }) => of === "table d1_migrations");
  const applied = migrated ? d1.ask(database, ["SELECT name FROM d1_migrations"])[0].map((row) => row.name) : [];
  return readdirSync(join(server, "migrations"))
    .filter((name) => name.endsWith(".sql") && !applied.includes(name))
    .sort()
    .map((name) => ({ name, sql: readFileSync(join(server, "migrations", name), "utf8") }));
}

/** The copy made before this deploy, or null when nothing asks for one. */
function backUp({ worker, database }, names, waiting, file) {
  const backups = names.filter((name) => new RegExp(`^${worker}-backup-\\d{8}-\\d{6}-[0-9a-f]{8}$`).test(name)).sort();
  const code = codeVersion();
  const asked = process.env.ZUMROS_BACKUP === "1";
  if (waiting.length === 0 && !asked && backups.at(-1)?.endsWith(code)) {
    console.log(`The server's code has not changed since ${backups.at(-1)}; no new copy.`);
    return null;
  }
  const stamp = new Date().toISOString().replace(/[-:]/g, "").replace("T", "-").slice(0, 15);
  const name = `${worker}-backup-${stamp}-${code}`;
  const { held, local } = copyDatabase(d1, database, name, file);
  console.log(`${name} holds a whole copy of ${database}: ${describe(held)}.`);
  if (backups.length > 0) console.log(`Older copies: ${backups.join(", ")}.`);
  return { name, local };
}

/** Migrates a database whose data the migrations have already run on, in memory. */
function migrate(database, waiting, copy) {
  const expected = tryMigrations(copy.local, waiting);
  console.log(`Tried on the copy without an error: ${waiting.map((migration) => migration.name).join(", ")}.`);
  const { bookmark } = parsed(["d1", "time-travel", "info", database, "--json"], "the database's Time Travel bookmark");
  console.log(`Time Travel bookmark of ${database} before the migrations: ${bookmark}`);
  wrangler(["d1", "migrations", "apply", database, "--remote"]);
  const found = schemaDifferences(expected, schemaOf(remote(d1, database)));
  if (found.length > 0) {
    throw new Stop(`After the migrations ${database} is not as on the copy: ${found.join("; ")}. The new code is not deployed. The data from before is in ${copy.name}.`);
  }
}

function prepareDatabase(names, { worker, database }, dir) {
  const request = readRequest(server);
  if (request && request.into !== database) {
    throw new Stop(`restore.json makes ${request.into}, but wrangler.toml names ${database}; stopping.`);
  }
  if (!names.includes(database)) {
    if (!request) {
      const ours = names.filter((name) => name === worker || name.startsWith(`${worker}-`));
      if (ours.length === 0) return false;
      // Wrangler would make an empty database of that name, and the app would open without its accounts.
      throw new Stop(`There is no database called ${database}, but this account has ${ours.join(", ")}; stopping.`);
    }
    if (!names.includes(request.from)) throw new Stop(`There is no copy called ${request.from}; stopping.`);
    const { held, local } = copyDatabase(d1, request.from, database, join(dir, "copy.sql"));
    console.log(`${database} holds a whole copy of ${request.from}: ${describe(held)}.`);
    finishRestore(d1, request, names);
    const waiting = waitingMigrations(database, held.schema);
    if (waiting.length > 0) migrate(database, waiting, { name: request.from, local });
    return true;
  }

  const schema = schemaOf(remote(d1, database));
  if (request && !isFinished(d1, request, schema)) {
    throw new Stop(`${database} was not finished; stopping. Name another database in restore.json and wrangler.toml.`);
  }
  const waiting = waitingMigrations(database, schema);
  // An empty database is the first deploy's, stopped before its migrations: there is nothing to copy.
  const copy = schema.length === 0 ? null : backUp({ worker, database }, names, waiting, join(dir, "copy.sql"));
  // The new code reads the new columns from its first request, so the schema goes first.
  // Migrations only add to it, so the running code keeps working in between.
  if (copy !== null && waiting.length > 0) migrate(database, waiting, copy);
  else if (waiting.length > 0) wrangler(["d1", "migrations", "apply", database, "--remote"]);
  return true;
}

function main(dir) {
  const { worker, database } = settings();
  const ready = prepareDatabase(d1.names(), { worker, database }, dir);

  // wrangler deploy creates the D1 database on the first run (automatic provisioning).
  wrangler(["deploy"]);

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

  if (!ready) wrangler(["d1", "migrations", "apply", database, "--remote"]);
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
