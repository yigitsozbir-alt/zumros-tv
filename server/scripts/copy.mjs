// Copies a D1 database into a new one and proves the copy: both are read back and compared
// table by table, row by row. Nothing here changes a database that already exists.
import { createHash } from "node:crypto";
import { writeFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";

/** Ends the run; its message is all the log gets. */
export class Stop extends Error {}

const ATTEMPTS = 3;

// D1 keeps tables of its own (_cf_*), and SQLite has internal ones; neither is the app's.
const SCHEMA = `SELECT type, name, sql FROM sqlite_schema WHERE sql IS NOT NULL
  AND substr(name, 1, 7) <> 'sqlite_' AND substr(name, 1, 4) <> '_cf_'`;
const COUNTERS = "SELECT name FROM sqlite_schema WHERE name = 'sqlite_sequence'";

// What these scripts note in a database about itself, in its table meta. No copy takes it over.
const MARK = /^(copied|deployed|restored):/;

// D1 refuses a statement of 100,000 bytes or more, while one text may hold 2 MB: a long one is
// added to its row in pieces. A character takes at most 4 bytes.
const LONGEST_STATEMENT = 90_000;
const LONG_TEXT = 500;
const PIECES = /[^]{1,10000}/gu;

// Whether a database keeps the comments and the spacing of a definition is not the app's concern.
const TEXT_OR_COMMENT = /('[^']*'|"[^"]*"|`[^`]*`)|--[^\n]*|\/\*[^]*?\*\//g;
const bare = (sql) => sql.replace(TEXT_OR_COMMENT, (_, text) => text ?? " ").replace(/\s+/g, " ").trim();
const plain = (objects) => objects.map(({ type, name, sql }) => ({ of: `${type} ${name}`, sql: bare(sql) }));

/** The tables, indexes, triggers and views. `ask` runs statements and returns the rows of each. */
export const schemaOf = (ask) => plain(ask([SCHEMA])[0]);

/** Everything a database holds, and how many rows it counts itself. */
function read(ask) {
  const [objects, counters] = ask([SCHEMA, COUNTERS]);
  const tables = [...objects.filter(({ type }) => type === "table"), ...counters].map(({ name }) => name);
  if (tables.length === 0) return { objects, rows: new Map() };
  const [[counts], ...answers] = ask([
    `SELECT ${tables.map((table) => `(SELECT count(*) FROM "${table}") AS "${table}"`).join(", ")}`,
    ...tables.map((table) => `SELECT * FROM "${table}"`),
  ]);
  const own = (table, rows) => (table === "meta" ? rows.filter(({ key }) => !MARK.test(key)) : rows);
  return {
    objects,
    rows: new Map(tables.map((table, i) => [table, { rows: own(table, answers[i]), missing: counts[table] - answers[i].length }])),
  };
}

/** What can be compared: the schema, and for each table the number of rows and a digest of them. */
const summary = ({ objects, rows }) => ({
  schema: plain(objects),
  tables: new Map([...rows].map(([table, of]) => [table, { rows: of.rows.length + of.missing, digest: digest(of.rows) }])),
});
export const contents = (ask) => summary(read(ask));

function digest(rows) {
  const lines = rows.map((row) => JSON.stringify(Object.keys(row).sort().map((column) => [column, row[column]])));
  return createHash("sha256").update(lines.sort().join("\n")).digest("hex");
}

const literal = (value) => (value === null ? "NULL" : typeof value === "string" ? `'${value.replaceAll("'", "''")}'` : String(value));

/** The statements that write one row. */
function insert(table, row) {
  const cells = Object.entries(row);
  const into = (of) => `INSERT INTO "${table}" (${of.map(([column]) => `"${column}"`).join(", ")}) VALUES (${of.map(([, value]) => literal(value)).join(", ")})`;
  const whole = into(cells);
  if (Buffer.byteLength(whole) < LONGEST_STATEMENT) return [whole];
  const isLong = ([, value]) => typeof value === "string" && value.length > LONG_TEXT;
  const itself = cells.filter((cell) => !isLong(cell)).map(([column, value]) => `"${column}" IS ${literal(value)}`).join(" AND ");
  return [
    into(cells.map((cell) => (isLong(cell) ? [cell[0], ""] : cell))),
    ...cells.filter(isLong).flatMap(([column, value]) =>
      value.match(PIECES).map((piece) => `UPDATE "${table}" SET "${column}" = "${column}" || ${literal(piece)} WHERE ${itself}`),
    ),
  ];
}

/** The statements that give an empty database what was read. */
function statements({ objects, rows }) {
  const made = (tables) => objects.filter(({ type }) => (type === "table") === tables).map(({ sql }) => sql);
  const filled = [...rows].flatMap(([table, of]) => [
    // SQLite has filled this one itself by now, with the highest number present instead of the last one given.
    ...(table === "sqlite_sequence" ? ["DELETE FROM sqlite_sequence"] : []),
    ...of.rows.flatMap((row) => insert(table, row)),
  ]);
  // A row may name one that comes later.
  return ["PRAGMA defer_foreign_keys = TRUE", ...made(true), ...filled, ...made(false)];
}

/** How `copy` differs from `original`, in words that name tables and counts and never a value. */
export function differences(original, copy) {
  const found = schemaDifferences(original.schema, copy.schema);
  for (const [table, { rows, digest: of }] of original.tables) {
    const other = copy.tables.get(table);
    if (other === undefined) found.push(`table ${table} is missing`);
    else if (other.rows !== rows) found.push(`${table}: ${rows} rows against ${other.rows}`);
    else if (other.digest !== of) found.push(`${table}: ${rows} rows, but not the same ones`);
  }
  return found;
}

export function schemaDifferences(original, copy) {
  const found = [];
  const there = new Map(copy.map(({ of, sql }) => [of, sql]));
  for (const { of, sql } of original) {
    if (!there.has(of)) found.push(`${of} is missing`);
    else if (there.get(of) !== sql) found.push(`${of} has another definition`);
    there.delete(of);
  }
  for (const of of there.keys()) found.push(`${of} is not expected`);
  return found;
}

export function describe({ tables }) {
  const counted = [...tables].filter(([name]) => name !== "sqlite_sequence");
  const rows = counted.reduce((sum, [, table]) => sum + table.rows, 0);
  const all = createHash("sha256").update(JSON.stringify([...tables].sort())).digest("hex");
  return `${counted.length} tables, ${rows} rows, sha256 ${all.slice(0, 16)}`;
}

export const remote = (d1, name) => (statements) => d1.ask(name, statements);
const inMemory = (local) => (statements) => statements.map((sql) => local.prepare(sql).all());

/**
 * Makes `into` a copy of `from`, by way of `file`. Returns what both hold, and the same data in
 * memory, to try migrations on. Throws `Stop` on any doubt.
 */
export function copyDatabase(d1, from, into, file) {
  const original = readAtRest(d1, from);
  const held = summary(original);
  const script = statements(original);
  const local = new DatabaseSync(":memory:");
  try {
    local.exec(["BEGIN", ...script, "COMMIT;"].join(";\n"));
  } catch {
    // SQLite's message can quote the rows.
    throw new Stop(`What ${from} holds cannot be loaded; stopping.`);
  }
  refuse(differences(held, contents(inMemory(local))), `${from} was not read whole`);

  writeFileSync(file, `${script.join(";\n")};\n`);
  d1.create(into);
  d1.load(into, file);
  refuse(differences(held, contents(remote(d1, into))), `${into} is not the same as ${from}`);
  return { held, local };
}

/** Reads at a moment when nobody writes: what the database holds is the same twice. */
function readAtRest(d1, name) {
  let before = read(remote(d1, name));
  for (let attempt = 1; attempt <= ATTEMPTS; attempt++) {
    const after = read(remote(d1, name));
    if (differences(summary(before), summary(after)).length === 0) return after;
    console.log(`${name} was written to while it was read; trying again.`);
    before = after;
  }
  throw new Stop(`${name} was written to during each of ${ATTEMPTS} readings; stopping. Run the build again later.`);
}

function refuse(found, what) {
  if (found.length > 0) throw new Stop(`${what}: ${found.join("; ")}. Stopping.`);
}

/** What the scripts noted in a database about itself. */
export function marks(d1, name) {
  const ask = remote(d1, name);
  if (!schemaOf(ask).some(({ of }) => of === "table meta")) return [];
  return ask(["SELECT key FROM meta"])[0].map(({ key }) => key).filter((key) => MARK.test(key));
}
export const mark = (d1, name, key) => d1.ask(name, [`INSERT INTO meta (key, value) VALUES ('${key}', ${Date.now()})`]);

/** What the migrations make and `schema` lacks. What else it holds is not theirs. */
export function lacking(migrations, schema) {
  const made = tryMigrations(new DatabaseSync(":memory:"), migrations);
  return schemaDifferences(made, schema).filter((found) => !found.endsWith("is not expected"));
}

/** Runs the waiting migrations on the copy in memory, and returns the schema they lead to. */
export function tryMigrations(local, migrations) {
  for (const { name, sql } of migrations) {
    try {
      local.exec(`BEGIN; ${sql}\n COMMIT;`);
    } catch (error) {
      throw new Stop(`${name} fails on a copy of the data (${error.message}); stopping.`);
    }
  }
  const broken = local.prepare("PRAGMA foreign_key_check").all().length;
  const [{ integrity_check: integrity }] = local.prepare("PRAGMA integrity_check").all();
  if (broken > 0 || integrity !== "ok") {
    throw new Stop(`The migrations leave a copy of the data broken (${broken} dangling references, integrity: ${integrity}); stopping.`);
  }
  return schemaOf(inMemory(local));
}
