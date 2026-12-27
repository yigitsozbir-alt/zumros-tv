// Copies a D1 database into a new one and proves the copy: both are read back and compared
// table by table, row by row. Nothing here changes a database that already exists.
import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";

/** Ends the run; its message is all the log gets. */
export class Stop extends Error {}

const ATTEMPTS = 3;

// D1 keeps tables of its own (_cf_*), and SQLite has internal ones; neither is the app's.
const SCHEMA = `SELECT type, name, sql FROM sqlite_schema WHERE sql IS NOT NULL
  AND substr(name, 1, 7) <> 'sqlite_' AND substr(name, 1, 4) <> '_cf_'`;
const COUNTERS = "SELECT name FROM sqlite_schema WHERE name = 'sqlite_sequence'";

/** The tables, indexes, triggers and views. `ask` runs statements and returns the rows of each. */
export function schemaOf(ask) {
  return ask([SCHEMA])[0].map(({ type, name, sql }) => ({ of: `${type} ${name}`, sql: sql.replace(/\s+/g, " ") }));
}

/** What a database holds: its schema, and for each table the number of rows and a digest of them. */
export function contents(ask) {
  const schema = schemaOf(ask);
  const names = schema.filter(({ of }) => of.startsWith("table ")).map(({ of }) => of.slice("table ".length));
  if (names.length === 0) return { schema, tables: new Map() };
  const tables = [...names, ...ask([COUNTERS])[0].map((counter) => counter.name)];
  const rows = ask(tables.map((table) => `SELECT * FROM "${table}"`));
  return { schema, tables: new Map(tables.map((table, i) => [table, { rows: rows[i].length, digest: digest(rows[i]) }])) };
}

function digest(rows) {
  const lines = rows.map((row) =>
    JSON.stringify(
      Object.keys(row)
        .sort()
        .map((column) => [column, row[column] instanceof Uint8Array ? [...row[column]] : row[column]]),
    ),
  );
  return createHash("sha256").update(lines.sort().join("\n")).digest("hex");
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
  const held = exportWhole(d1, from, file);
  const local = new DatabaseSync(":memory:");
  try {
    // The export names rows before the rows they refer to exist only inside one transaction.
    local.exec(`BEGIN; ${readFileSync(file, "utf8")}\n COMMIT;`);
  } catch {
    // SQLite's message can quote the rows.
    throw new Stop(`The export of ${from} cannot be loaded; stopping.`);
  }
  refuse(differences(held, contents(inMemory(local))), `The export of ${from} is not whole`);

  d1.create(into);
  d1.load(into, file);
  refuse(differences(held, contents(remote(d1, into))), `${into} is not the same as ${from}`);
  return { held, local };
}

/** Exports at a moment when nobody wrote: what the database holds is the same before and after. */
function exportWhole(d1, name, file) {
  for (let attempt = 1; attempt <= ATTEMPTS; attempt++) {
    const before = contents(remote(d1, name));
    d1.save(name, file);
    const after = contents(remote(d1, name));
    if (differences(before, after).length === 0) return after;
    console.log(`${name} was written to during the export; trying again.`);
  }
  throw new Stop(`${name} was written to during each of ${ATTEMPTS} exports; stopping. Run the build again later.`);
}

function refuse(found, what) {
  if (found.length > 0) throw new Stop(`${what}: ${found.join("; ")}. Stopping.`);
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
