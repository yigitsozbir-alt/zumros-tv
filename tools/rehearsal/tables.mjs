// The database a restore made, beside the copy it was made from: every table, row by row. What a
// restore changes on purpose is named here (server/scripts/restore.mjs, finishRestore); anything
// else that is not the same is a difference. In the owner's language, for the rehearsal's log.
import { schemaDifferences, schemaOf } from "../../server/scripts/copy.mjs";

/** `column`: gets new values; `emptied`: no row comes back; `added`: rows that follow those of the copy. */
const ON_PURPOSE = {
  audit: { added: 1 },
  codes: { emptied: true },
  devices: { column: "revoked_at" },
  documents: { column: "rev" },
  meta: { column: "value" },
  pairings: { emptied: true },
};

/** Without what the scripts note in a database about itself. */
const data = (table, rows) => (table === "meta" ? rows.filter(({ key }) => !key.includes(":")) : rows);
const without = (column) => ({ [column]: _, ...rest }) => rest;

/** `copy` and `restored` run statements and return the rows of each; `migrations`: how many `restored` has had since. */
export function beside(copy, restored, migrations = 0) {
  const [before, after] = [schemaOf(copy), schemaOf(restored)];
  const tables = before.filter(({ of }) => of.startsWith("table ")).map(({ of }) => of.slice("table ".length)).sort();
  const there = tables.filter((table) => after.some(({ of }) => of === `table ${table}`));
  // The columns of the copy: a migration may have added some.
  const columns = copy(tables.map((table) => `PRAGMA table_info("${table}")`)).map((rows) => rows.map(({ name }) => `"${name}"`).join(", "));
  const rowsOf = (ask, names) => {
    if (names.length === 0) return {};
    const answers = ask(names.map((table) => `SELECT ${columns[tables.indexOf(table)]} FROM "${table}" ORDER BY rowid`));
    return Object.fromEntries(names.map((table, i) => [table, data(table, answers[i])]));
  };
  const [was, is] = [rowsOf(copy, tables), rowsOf(restored, there)];

  const lines = tables.map((table) => {
    const count = `${table}: ${was[table].length} satır`;
    if (!there.includes(table)) return { text: `${count}, geri yüklenende YOK`, same: false };
    const { column, emptied, added = 0 } = table === "d1_migrations" ? { added: migrations } : (ON_PURPOSE[table] ?? {});
    const expected = emptied ? [] : was[table];
    const kept = is[table].slice(0, expected.length);
    const text = (rows) => JSON.stringify(rows.map(without(column)));
    if (is[table].length !== expected.length + added || text(kept) !== text(expected)) {
      return { text: `${count}, geri yüklenende ${is[table].length}, FARKLI`, same: false };
    }
    if (emptied && was[table].length > 0) return { text: `${count}, bilerek boşaltıldı`, same: true };
    const changed = kept.filter((row, i) => row[column] !== expected[i][column]).length;
    return { text: `${count}, aynı${changed === 0 ? "" : `; bilerek değişen ${column}: ${changed} satırda`}${added === 0 ? "" : `; bilerek eklenen ${added}`}`, same: true };
  });
  if (migrations === 0) {
    const found = schemaDifferences(before, after);
    lines.push({ text: `tablo ve dizin tanımları: ${found.length === 0 ? "aynı" : `FARKLI: ${found.join("; ")}`}`, same: found.length === 0 });
  }
  const wrong = lines.filter((line) => !line.same).length;
  return { lines, same: wrong === 0, summary: `${tables.length} tablo, ${wrong === 0 ? "beklenmeyen fark yok" : `FARKLI olan ${wrong}`}` };
}
