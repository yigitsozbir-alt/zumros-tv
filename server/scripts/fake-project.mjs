// A server folder and a Cloudflare account of made-up data for each test, with real SQLite files
// behind the stand-in for wrangler (fake-wrangler.mjs).
import { spawnSync } from "node:child_process";
import { chmodSync, cpSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { DatabaseSync } from "node:sqlite";
import { fileURLToPath } from "node:url";

export const real = fileURLToPath(new URL("..", import.meta.url));
export const LIVE = "zumros-tv";
const BACKUP = /^zumros-tv-backup-\d{8}-\d{6}-[0-9a-f]{8}$/;
const KEYS = "PEPPER,SOURCE_KEY";
export const MIGRATIONS = readdirSync(join(real, "migrations")).sort();

/** Rows with what an export could get wrong: quotes, line breaks, semicolons, empty and missing values. */
const DATA = `
  INSERT INTO users (id, username, display_name, role, auth_hash, created_at) VALUES
    ('u-admin', 'yigit', 'Yiğit', 'admin', 'verifier-one', 1), ('u-user', 'zumra', 'Zümra', 'user', 'verifier-two', 2);
  INSERT INTO devices (id, user_id, name, platform, token_hash, created_at, last_seen_at, revoked_at) VALUES
    ('d-tv', 'u-user', 'Salon ''TV''; eski', 'android-tv', 'token-tv', 3, 4, NULL),
    ('d-old', 'u-user', 'Two\nlines', 'android-phone', 'token-old', 3, 4, 5),
    ('d-lost', 'u-admin', '', 'web', 'token-lost', 3, 4, NULL);
  INSERT INTO sources (id, name, kind, config, display_host, created_at, updated_at) VALUES ('s-1', 'Demo', 'm3u', 'v1:sealed', 'lists.example.com', 1, 1);
  INSERT INTO source_access VALUES ('s-1', 'u-admin'), ('s-1', 'u-user');
  INSERT INTO documents VALUES ('u-user', 'settings', 7, 1, '{"schema":1}'), ('u-user', 'lineup:s-1', 9, 1, '{"order":[3,1,2]}');
  INSERT INTO pairings VALUES ('p-1', 'pairing-hash', 'secret-hash', 'Mutfak', 'android-tv', NULL, 1, 9999999999999, 'u-user', 'u-admin', 2);
  INSERT INTO codes VALUES ('code-hash', 'invite', 'u-user', 'u-admin', 1, 9999999999999, NULL);
  INSERT INTO audit (at, action) VALUES (1, 'setup'), (2, 'login');
  DELETE FROM audit WHERE id = 2;
  UPDATE meta SET value = 41 WHERE key = 'catalog_rev';`;

/** A server folder of its own with the real scripts, and an account with the databases given. */
export function project({ live = 2, data = DATA } = {}) {
  const root = mkdtempSync(join(tmpdir(), "deploy-test-"));
  const at = { root, server: join(root, "server"), cloud: join(root, "cloud"), tmp: join(root, "tmp") };
  for (const folder of [at.cloud, at.tmp, join(at.server, "src")]) mkdirSync(folder, { recursive: true });
  cpSync(join(real, "scripts"), join(at.server, "scripts"), { recursive: true });
  cpSync(join(real, "migrations"), join(at.server, "migrations"), { recursive: true });
  cpSync(join(real, "wrangler.toml"), join(at.server, "wrangler.toml"));
  chmodSync(join(at.server, "scripts/fake-wrangler.mjs"), 0o755);
  writeFileSync(join(at.server, "src/index.ts"), "export default {};\n");
  if (live !== null) {
    const db = new DatabaseSync(join(at.cloud, `${LIVE}.sqlite`));
    db.exec("CREATE TABLE d1_migrations (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT UNIQUE)");
    for (const name of MIGRATIONS.slice(0, live)) {
      db.exec(readFileSync(join(real, "migrations", name), "utf8"));
      db.prepare("INSERT INTO d1_migrations (name) VALUES (?)").run(name);
    }
    db.exec(data);
    writeFileSync(join(at.cloud, "live.txt"), LIVE);
  }
  return at;
}

/** Names hold the time to the second, and two real builds are further apart than that. */
export function nextSecond(at) {
  const now = () => new Date().toISOString().replace(/[-:]/g, "").replace("T", "-").slice(0, 15);
  while (databases(at).some((name) => name.includes(now()))) Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 20);
}

export function deploy(at, { fault = "", secrets = KEYS, env = {} } = {}) {
  nextSecond(at);
  const log = join(at.cloud, "calls.jsonl");
  writeFileSync(log, "");
  const result = spawnSync(process.execPath, [join(at.server, "scripts/deploy.mjs")], {
    env: {
      ...process.env,
      ZUMROS_WRANGLER: join(at.server, "scripts/fake-wrangler.mjs"),
      NODE_NO_WARNINGS: "1",
      TMPDIR: at.tmp,
      FAKE_CLOUD: at.cloud,
      FAKE_FAULT: fault,
      FAKE_SECRETS: secrets,
      ZUMROS_BACKUP: "",
      ...env,
    },
    encoding: "utf8",
  });
  const calls = readFileSync(log, "utf8").split("\n").filter(Boolean).map((line) => JSON.parse(line));
  return { status: result.status, output: result.stdout + result.stderr, calls };
}

export const databases = (at) => readdirSync(at.cloud).filter((f) => f.endsWith(".sqlite")).map((f) => f.slice(0, -7)).sort();
export const backups = (at) => databases(at).filter((name) => BACKUP.test(name));
export const commands = (calls) => calls.map((call) => call.args.join(" "));
/** Everything but the reading. */
export const steps = (calls) => commands(calls).filter((line) => !line.includes(" --command "));
export const query = (at, name, sql) => new DatabaseSync(join(at.cloud, `${name}.sqlite`), { readOnly: true }).prepare(sql).all().map((row) => ({ ...row }));
const MARK = /^(copied|deployed|restored):/;
/** What the scripts noted in a database about itself. */
export const marks = (at, name) => query(at, name, "SELECT key FROM meta").map((row) => row.key).filter((key) => MARK.test(key));
/** Every row of every table but those notes, and the schema. */
export function whole(at, name) {
  const objects = query(at, name, "SELECT type, name, sql FROM sqlite_schema WHERE sql IS NOT NULL ORDER BY type, name");
  const rows = (table) => query(at, name, `SELECT * FROM "${table}"`).filter((row) => table !== "meta" || !MARK.test(row.key));
  return { objects, rows: objects.filter((o) => o.type === "table").map((o) => [o.name, rows(o.name)]) };
}
export const change = (at, name, sql) => new DatabaseSync(join(at.cloud, `${name}.sqlite`)).exec(sql);
