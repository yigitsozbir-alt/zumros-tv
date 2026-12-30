// A restore: the Worker moves to a new database made from a copy. The damaged database and the
// copy stay as they are, so a restore can itself be taken back (docs/operations.md §5).
//
// It is asked for in a commit: restore.json names the copy and the new database, and
// wrangler.toml names the new database. To write both:
//   node scripts/restore.mjs <copy> [<damaged database>]
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { Stop, mark, marks } from "./copy.mjs";

const NAME = /^[a-z0-9][a-z0-9_-]{0,63}$/;
const ID = /^[\w-]+$/;
const RESTORED = /-restored-\d{8}-\d{6}$/;

/** `{ from, into, damaged }` from restore.json, or null without one. */
export function readRequest(server) {
  const file = join(server, "restore.json");
  if (!existsSync(file)) return null;
  let request;
  try {
    request = JSON.parse(readFileSync(file, "utf8"));
  } catch {
    throw new Stop("restore.json cannot be read; stopping.");
  }
  const { from, into, damaged = null } = request ?? {};
  const names = damaged === null ? [from, into] : [from, into, damaged];
  if (!names.every((name) => typeof name === "string" && NAME.test(name)) || new Set(names).size !== names.length) {
    throw new Stop("restore.json must name a copy (from), a new database (into) and, if there is one, the damaged database; stopping.");
  }
  return { from, into, damaged };
}

/** Noted last. With the copy's name in it, naming another copy is another restore. */
const done = ({ from, into }) => `restored:${into}:${from}`;
export const isFinished = (d1, request) => marks(d1, request.into).includes(done(request));

/** What must not come back with old data, and what devices need in order to notice that it did. */
export function finishRestore(d1, request, names) {
  const now = Date.now();
  const seconds = Math.floor(now / 1000);
  const [devices, accounts] = [withoutAccess(d1, request, names, "devices"), withoutAccess(d1, request, names, "users")];
  const list = (ids) => ids.map((id) => `'${id}'`).join(", ");
  d1.ask(request.into, [
    ...(devices.ids.length > 0 ? [`UPDATE devices SET revoked_at = ${now} WHERE revoked_at IS NULL AND id IN (${list(devices.ids)})`] : []),
    ...(accounts.ids.length > 0 ? [`UPDATE users SET disabled = 1 WHERE id IN (${list(accounts.ids)})`] : []),
    // Codes used since the copy would work once more.
    "DELETE FROM codes",
    "DELETE FROM pairings",
    // A device compares these numbers with the ones it has. Counting on from the copy would reach
    // numbers it has already seen with other content; the clock is ahead of them all.
    `UPDATE meta SET value = CASE key WHEN 'catalog_rev' THEN ${seconds} ELSE ${now} END WHERE key IN ('catalog_rev', 'catalog_changed_at')`,
    `UPDATE documents SET rev = ${seconds}`,
    `INSERT INTO audit (at, action, target_type, detail) VALUES (${now}, 'database.restore', 'database', '${JSON.stringify({ from: request.from })}')`,
  ]);
  mark(d1, request.into, done(request));
  console.log(`Restored. Revoked again: ${devices.ids.length} devices; disabled again: ${accounts.ids.length} accounts.`);
  if (!devices.known || !accounts.known) {
    console.log("What was revoked or disabled since the copy is not known for certain: check Cihazlar and Kullanıcılar in the panel.");
  }
}

const NO_ACCESS = { devices: "revoked_at IS NOT NULL", users: "disabled = 1" };

/** Which rows of `table` lost their access in the damaged database, and whether it tells that of every row of the copy. */
function withoutAccess(d1, { into, damaged }, names, table) {
  const nothing = { ids: [], known: false };
  if (damaged === null || !names.includes(damaged)) return nothing;
  try {
    // An unfinished restore knows no more than its copy.
    if (RESTORED.test(damaged) && !marks(d1, damaged).some((key) => key.startsWith(`restored:${damaged}:`))) return nothing;
    const [all, gone] = d1.ask(damaged, [`SELECT id FROM ${table}`, `SELECT id FROM ${table} WHERE ${NO_ACCESS[table]}`]).map((rows) => rows.map(({ id }) => id));
    const [copied] = d1.ask(into, [`SELECT id FROM ${table}`]);
    return { ids: gone.filter((id) => ID.test(id)), known: copied.every(({ id }) => all.includes(id)) };
  } catch (error) {
    if (error instanceof Stop) return nothing;
    throw error;
  }
}

/** Writes restore.json and points wrangler.toml at the new database. */
function request(server, from, damaged) {
  const config = join(server, "wrangler.toml");
  const text = readFileSync(config, "utf8");
  const [line, present] = /^database_name = "([\w-]+)"$/m.exec(text);
  const worker = /^name = "([\w-]+)"$/m.exec(text)[1];
  const stamp = new Date().toISOString().replace(/[-:]/g, "").replace("T", "-").slice(0, 15);
  const wanted = { from, into: `${worker}-restored-${stamp}`, damaged: damaged ?? present };
  writeFileSync(join(server, "restore.json"), `${JSON.stringify(wanted, null, 2)}\n`);
  readRequest(server);
  writeFileSync(config, text.replace(line, `database_name = "${wanted.into}"`));
  console.log(`The next deploy makes ${wanted.into} from ${wanted.from} and moves the Worker to it.`);
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const [from, damaged] = process.argv.slice(2);
  if (!from) {
    console.error("usage: node scripts/restore.mjs <copy> [<damaged database>]");
    process.exit(2);
  }
  try {
    request(fileURLToPath(new URL("..", import.meta.url)), from, damaged);
  } catch (error) {
    if (!(error instanceof Stop)) throw error;
    console.error(error.message);
    process.exit(1);
  }
}
