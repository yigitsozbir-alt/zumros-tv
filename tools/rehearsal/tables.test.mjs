// The comparison of a restored database with its copy. Run: node --test tools/rehearsal/tables.test.mjs
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { test } from "node:test";
import { beside } from "./tables.mjs";

const TABLES = `
  CREATE TABLE users (id TEXT PRIMARY KEY, disabled INTEGER NOT NULL);
  CREATE TABLE devices (id TEXT PRIMARY KEY, name TEXT NOT NULL, revoked_at INTEGER);
  CREATE TABLE codes (hash TEXT PRIMARY KEY);
  CREATE TABLE pairings (id TEXT PRIMARY KEY);
  CREATE TABLE documents (user_id TEXT NOT NULL, rev INTEGER NOT NULL, doc TEXT NOT NULL);
  CREATE TABLE sources (id TEXT PRIMARY KEY, name TEXT NOT NULL);
  CREATE TABLE audit (id INTEGER PRIMARY KEY AUTOINCREMENT, action TEXT NOT NULL);
  CREATE TABLE meta (key TEXT PRIMARY KEY, value INTEGER NOT NULL);
  CREATE TABLE d1_migrations (id INTEGER PRIMARY KEY, name TEXT);
  CREATE INDEX sources_by_name ON sources (name);
  INSERT INTO users VALUES ('u1', 0), ('u2', 0);
  INSERT INTO devices VALUES ('d1', 'TV', NULL), ('d2', 'Web', NULL);
  INSERT INTO documents VALUES ('u1', 3, '{}'), ('u2', 4, '{"a":1}');
  INSERT INTO sources VALUES ('s1', 'One'), ('s2', 'Two');
  INSERT INTO audit (action) VALUES ('login'), ('login');
  INSERT INTO d1_migrations VALUES (1, '0001'), (2, '0002');
  INSERT INTO meta VALUES ('catalog_rev', 5), ('catalog_changed_at', 6);`;
/** What a restore does on purpose, after one device was signed out. */
const RESTORE = `
  UPDATE devices SET revoked_at = 99 WHERE id = 'd2';
  DELETE FROM codes;
  UPDATE documents SET rev = 1000;
  UPDATE meta SET value = 1000;
  INSERT INTO audit (action) VALUES ('database.restore');
  INSERT INTO meta VALUES ('restored:b:a', 1), ('deployed:x', 2);`;

function compared(more = "", migrations) {
  const [copy, restored] = ["INSERT INTO codes VALUES ('c1'); INSERT INTO meta VALUES ('copied:a:live', 1);", `INSERT INTO codes VALUES ('c1'); ${RESTORE} ${more}`].map((changes) => {
    const db = new DatabaseSync(":memory:");
    db.exec(`${TABLES} ${changes}`);
    return (statements) => statements.map((sql) => db.prepare(sql).all());
  });
  return beside(copy, restored, migrations);
}
const wrong = (result) => result.lines.filter((line) => !line.same).map((line) => line.text);

test("a restore as it should be: every table is the same, and what was changed on purpose is named", () => {
  const { lines, same, summary } = compared();
  assert.equal(same, true, JSON.stringify(lines));
  assert.deepEqual(lines.map((line) => line.text), [
    "audit: 2 satır, aynı; bilerek eklenen 1",
    "codes: 1 satır, bilerek boşaltıldı",
    "d1_migrations: 2 satır, aynı",
    "devices: 2 satır, aynı; bilerek değişen revoked_at: 1 satırda",
    "documents: 2 satır, aynı; bilerek değişen rev: 2 satırda",
    "meta: 2 satır, aynı; bilerek değişen value: 2 satırda",
    "pairings: 0 satır, aynı",
    "sources: 2 satır, aynı",
    "users: 2 satır, aynı",
    "tablo ve dizin tanımları: aynı",
  ]);
  assert.equal(summary, "9 tablo, beklenmeyen fark yok");
});

test("a row that is missing, changed or added is found in its table", () => {
  for (const [change, table] of [
    ["DELETE FROM sources WHERE id = 's2'", "sources"],
    ["UPDATE sources SET name = 'Three' WHERE id = 's2'", "sources"],
    ["INSERT INTO sources VALUES ('s3', 'Three')", "sources"],
    ["UPDATE users SET disabled = 1 WHERE id = 'u2'", "users"],
    ["UPDATE devices SET name = 'Phone' WHERE id = 'd2'", "devices"],
    ["UPDATE documents SET doc = '{}'", "documents"],
    ["DELETE FROM meta WHERE key = 'catalog_rev'", "meta"],
    ["DELETE FROM audit WHERE id = 1", "audit"],
    ["INSERT INTO audit (action) VALUES ('another')", "audit"],
    ["INSERT INTO codes VALUES ('c1')", "codes"],
    ["INSERT INTO d1_migrations VALUES (3, '0003')", "d1_migrations"],
  ]) {
    const result = compared(change);
    assert.equal(result.same, false, change);
    assert.deepEqual(wrong(result).map((text) => text.split(":")[0]), [table], change);
    assert.match(wrong(result)[0], /FARKLI/);
    assert.equal(result.summary, "9 tablo, FARKLI olan 1");
  }
});

test("a table or an index that is not there, or is another one, is found", () => {
  assert.deepEqual(wrong(compared("DROP TABLE sources")), ["sources: 2 satır, geri yüklenende YOK", "tablo ve dizin tanımları: FARKLI: table sources is missing; index sources_by_name is missing"]);
  assert.deepEqual(wrong(compared("DROP INDEX sources_by_name")), ["tablo ve dizin tanımları: FARKLI: index sources_by_name is missing"]);
});

test("after migrations the rows from before are compared in the columns they had, and only that many migrations are expected", () => {
  const migration = "ALTER TABLE sources ADD COLUMN owner_id TEXT; CREATE TABLE rooms (id TEXT); INSERT INTO d1_migrations VALUES (3, '0003');";
  const result = compared(migration, 1);
  assert.equal(result.same, true, JSON.stringify(result.lines));
  assert.ok(result.lines.some((line) => line.text === "d1_migrations: 2 satır, aynı; bilerek eklenen 1"));
  assert.ok(!result.lines.some((line) => line.text.startsWith("tablo ve dizin")));
  assert.deepEqual(wrong(compared(`${migration} DELETE FROM sources WHERE id = 's1'`, 1)), ["sources: 2 satır, geri yüklenende 1, FARKLI"]);
  assert.deepEqual(wrong(compared(migration, 2)), ["d1_migrations: 2 satır, geri yüklenende 3, FARKLI"]);
});
