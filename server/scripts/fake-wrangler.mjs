#!/usr/bin/env node
// A stand-in for wrangler and the Cloudflare account behind it, for the tests here only: every D1
// database is a SQLite file in $FAKE_CLOUD, every call is recorded, and $FAKE_FAULT plants one
// fault. Nothing here reaches a network.
import { appendFileSync, existsSync, readFileSync, readdirSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { DatabaseSync } from "node:sqlite";

const cloud = process.env.FAKE_CLOUD;
const fault = process.env.FAKE_FAULT ?? "";
const args = process.argv.slice(2);
const command = args.join(" ");
const stdin = args[0] === "secret" && args[1] === "put" ? readFileSync(0, "utf8") : "";
appendFileSync(join(cloud, "calls.jsonl"), JSON.stringify({ args, stdin }) + "\n");

const file = (name) => join(cloud, `${name}.sqlite`);
const names = () => readdirSync(cloud).filter((f) => f.endsWith(".sqlite")).map((f) => f.slice(0, -7));
const fail = (message) => {
  console.error(message);
  process.exit(7);
};
const open = (name) => {
  if (!existsSync(file(name))) fail(`Couldn't find DB with name '${name}'`);
  return new DatabaseSync(file(name));
};
const planted = (kind) => fault.startsWith(`${kind}:`) && fault.slice(kind.length + 1);
const option = (name) => args[args.indexOf(name) + 1];

if (planted("fail") && command.startsWith(planted("fail"))) fail("planted failure");

/** The statements D1's own export writes: tables with their rows first, then the indexes. */
function dump(db) {
  const quoted = (value) =>
    value === null ? "NULL" : typeof value === "number" ? String(value) : `'${value.replaceAll("'", "''")}'`;
  const out = ["PRAGMA defer_foreign_keys=TRUE;"];
  const tables = db
    .prepare("SELECT name, sql FROM sqlite_schema WHERE type = 'table' AND sql IS NOT NULL ORDER BY name = 'sqlite_sequence', rowid")
    .all();
  for (const { name, sql } of tables) {
    out.push(name === "sqlite_sequence" ? "DELETE FROM sqlite_sequence;" : `${sql};`);
    const statement = db.prepare(`SELECT * FROM "${name}"`);
    const columns = statement.columns().map((column) => `"${column.name}"`).join(",");
    for (const row of statement.all()) {
      out.push(`INSERT INTO "${name}" (${columns}) VALUES(${Object.values(row).map(quoted).join(",")});`);
    }
  }
  const rest = db.prepare("SELECT sql FROM sqlite_schema WHERE type <> 'table' AND sql IS NOT NULL ORDER BY type").all();
  return [...out, ...rest.map(({ sql }) => `${sql};`)];
}

const [group, action, name] = args;

if (group === "d1" && action === "list") {
  if (fault === "names:unreadable") console.log("not json");
  else console.log(JSON.stringify(names().map((each) => ({ uuid: `id-${each}`, name: each }))));
} else if (group === "d1" && action === "create") {
  if (existsSync(file(name))) fail("A database with that name already exists");
  if (names().length >= 10) fail("You have reached the maximum number of databases");
  writeFileSync(file(name), "");
} else if (group === "d1" && action === "export") {
  // Wrangler prints an address that opens the whole export for an hour.
  console.log("You can also download your export from the following URL manually: https://signed.invalid/whole-database");
  const db = open(name);
  let text = dump(db).join("\n") + "\n";
  const cut = planted("export-cut");
  if (cut) text = text.slice(0, Math.floor(text.length * Number(cut)));
  const within = planted("export-cut-after");
  if (within) text = text.slice(0, text.indexOf(within) + within.length);
  const drop = planted("export-drops");
  if (drop) text = text.split(";\n").filter((statement) => !statement.startsWith(drop)).join(";\n");
  writeFileSync(option("--output"), text);
  const busy = planted("busy");
  const turn = join(cloud, "busy.txt");
  const times = existsSync(turn) ? Number(readFileSync(turn, "utf8")) : 0;
  if (busy && times < Number(busy)) {
    writeFileSync(turn, String(times + 1));
    db.exec("INSERT INTO audit (at, action) VALUES (1, 'somebody used the app meanwhile')");
  }
} else if (group === "d1" && action === "execute" && args.includes("--file")) {
  const db = open(name);
  db.exec(`BEGIN; ${readFileSync(option("--file"), "utf8")} COMMIT;`);
  const change = planted("import-then");
  if (change) db.exec(change);
} else if (group === "d1" && action === "execute") {
  if (planted("unreadable") === name) fail("planted: the database cannot be read");
  const db = open(name);
  const statements = option("--command").split(/;\s+/).filter(Boolean);
  const results = statements.map((sql) => ({ results: db.prepare(sql).all(), success: true, meta: { duration: 0 } }));
  console.log(JSON.stringify(results));
} else if (group === "d1" && action === "time-travel") {
  open(args[3]);
  console.log(JSON.stringify({ bookmark: "0000-made-up-bookmark" }));
} else if (group === "d1" && action === "migrations") {
  const db = open(args[3]);
  db.exec("CREATE TABLE IF NOT EXISTS d1_migrations (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT UNIQUE)");
  const applied = db.prepare("SELECT name FROM d1_migrations").all().map((row) => row.name);
  for (const migration of readdirSync("migrations").filter((f) => f.endsWith(".sql")).sort()) {
    if (applied.includes(migration)) continue;
    db.exec(readFileSync(join("migrations", migration), "utf8"));
    db.prepare("INSERT INTO d1_migrations (name) VALUES (?)").run(migration);
  }
  const change = planted("migrate-then");
  if (change) db.exec(change);
} else if (group === "deploy") {
  // Automatic provisioning: a database that wrangler.toml names and the account lacks is made, empty.
  const wanted = /^database_name = "(.+)"$/m.exec(readFileSync("wrangler.toml", "utf8"))[1];
  if (!existsSync(file(wanted))) writeFileSync(file(wanted), "");
  writeFileSync(join(cloud, "live.txt"), wanted);
} else if (group === "secret" && action === "list") {
  const secrets = (process.env.FAKE_SECRETS ?? "").split(",").filter(Boolean);
  console.log(JSON.stringify(secrets.map((each) => ({ name: each, type: "secret_text" }))));
} else if (group !== "secret") {
  fail(`fake-wrangler does not know: ${command}`);
}
