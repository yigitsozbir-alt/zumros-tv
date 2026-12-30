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
/** What a database keeps of a statement: some D1 may drop the comments in it. */
const kept = (sql) => (fault === "comments:dropped" ? sql.replace(/--[^\n]*/g, "") : sql);
const open = (name) => {
  if (!existsSync(file(name))) fail(`Couldn't find DB with name '${name}'`);
  return new DatabaseSync(file(name));
};
const planted = (kind) => fault.startsWith(`${kind}:`) && fault.slice(kind.length + 1);
const option = (name) => args[args.indexOf(name) + 1];

if (planted("fail") && command.startsWith(planted("fail"))) {
  // With --json wrangler gives its reason on the standard output.
  if (args.includes("--json")) console.log(JSON.stringify({ error: { text: "A request to /accounts/0123abcd/d1 failed.", notes: [{ text: "planted reason" }] } }));
  fail("planted failure");
}

/** The statements in `sql`; D1 refuses one of 100,000 bytes or more. */
function split(sql) {
  const statements = [];
  let start = 0;
  let within = "";
  for (let i = 0; i < sql.length; i++) {
    if (within === "comment") within = sql[i] === "\n" ? "" : within;
    else if (sql[i] === "'") within = within === "text" ? "" : "text";
    else if (within === "" && sql.startsWith("--", i)) within = "comment";
    else if (within === "" && sql[i] === ";") {
      statements.push(sql.slice(start, i));
      start = i + 1;
    }
  }
  statements.push(sql.slice(start));
  if (statements.some((statement) => Buffer.byteLength(statement) >= 100_000)) fail("statement too long: SQLITE_TOOBIG");
  return statements.filter((statement) => statement.trim() !== "");
}

const [group, action, name] = args;

if (group === "d1" && action === "list") {
  const again = readFileSync(join(cloud, "calls.jsonl"), "utf8").split('"d1","list"').length > 2;
  const listed = names().filter((each) => !(again && each === planted("list-loses")));
  if (fault === "names:unreadable") console.log("not json");
  else console.log(JSON.stringify(listed.map((each) => ({ uuid: `id-${each}`, name: each }))));
} else if (group === "d1" && action === "create") {
  if (existsSync(file(name))) fail("A database with that name already exists");
  if (names().length >= 10) fail("You have reached the maximum number of databases");
  writeFileSync(file(name), "");
} else if (group === "d1" && action === "execute" && args.includes("--file")) {
  const db = open(name);
  db.exec("BEGIN");
  for (const statement of split(readFileSync(option("--file"), "utf8"))) db.exec(kept(statement));
  db.exec("COMMIT");
  const change = planted("import-then");
  if (change) db.exec(change);
} else if (group === "d1" && action === "execute") {
  if (planted("unreadable") === name) fail("planted: the database cannot be read");
  const db = open(name);
  const statements = split(option("--command"));
  const results = statements.map((sql) => ({ results: db.prepare(sql).all(), success: true, meta: { duration: 0 } }));
  const everything = statements.some((sql) => sql.trim() === 'SELECT * FROM "audit"') && !/-(backup|restored)-/.test(name);
  const lacks = everything && planted("answer-lacks");
  if (lacks) results[statements.findIndex((sql) => sql.trim() === `SELECT * FROM "${lacks}"`)].results.pop();
  const answer = JSON.stringify(results);
  console.log(everything && fault === "answer:cut" ? answer.slice(0, answer.length / 2) : answer);
  const busy = everything && planted("busy");
  const turn = join(cloud, "busy.txt");
  const times = existsSync(turn) ? Number(readFileSync(turn, "utf8")) : 0;
  if (busy && times < Number(busy)) {
    writeFileSync(turn, String(times + 1));
    db.exec("INSERT INTO audit (at, action) VALUES (1, 'somebody used the app meanwhile')");
  }
} else if (group === "d1" && action === "time-travel") {
  open(args[3]);
  console.log(JSON.stringify({ bookmark: "0000-made-up-bookmark" }));
} else if (group === "d1" && action === "migrations") {
  const db = open(args[3]);
  db.exec("CREATE TABLE IF NOT EXISTS d1_migrations (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT UNIQUE)");
  const applied = db.prepare("SELECT name FROM d1_migrations").all().map((row) => row.name);
  for (const migration of readdirSync("migrations").filter((f) => f.endsWith(".sql")).sort()) {
    if (applied.includes(migration)) continue;
    db.exec(kept(readFileSync(join("migrations", migration), "utf8")));
    db.prepare("INSERT INTO d1_migrations (name) VALUES (?)").run(migration);
  }
  const change = planted("migrate-then");
  if (change) db.exec(change);
} else if (group === "deploy") {
  const config = readFileSync(args.includes("--config") ? option("--config") : "wrangler.toml", "utf8");
  const [, wanted] = /^database_name = "(.+)"$/m.exec(config);
  const id = /^database_id = "id-(.+)"$/m.exec(config)?.[1];
  const live = join(cloud, "live.txt");
  // Without an id wrangler looks up the database that the Worker has now, and gets no further if
  // that one is gone; a database that the account lacks is made, empty.
  const needed = id ?? (existsSync(live) ? readFileSync(live, "utf8") : null);
  if (needed !== null && !existsSync(file(needed))) fail(`The database id-${needed} could not be found [code: 7404]`);
  if (id === undefined && !existsSync(file(wanted))) writeFileSync(file(wanted), "");
  writeFileSync(live, id ?? wanted);
} else if (group === "secret" && action === "list") {
  const secrets = (process.env.FAKE_SECRETS ?? "").split(",").filter(Boolean);
  console.log(JSON.stringify(secrets.map((each) => ({ name: each, type: "secret_text" }))));
} else if (group !== "secret") {
  fail(`fake-wrangler does not know: ${command}`);
}
