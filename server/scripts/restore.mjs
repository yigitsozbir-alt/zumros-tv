// A restore: the Worker moves to a new database made from a copy. The damaged database and the
// copy stay as they are, so a restore can itself be taken back (docs/operations.md §5).
//
// It is asked for in a commit: restore.json names the copy and the new database, and
// wrangler.toml names the new database. To write both:
//   node scripts/restore.mjs <copy> [<damaged database>]
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { Stop } from "./copy.mjs";

const NAME = /^[a-z0-9][a-z0-9_-]{0,63}$/;
const ID = /^[\w-]+$/;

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

/** Written last, under the new database's own name: a copy of a restored database is not itself one. */
const mark = (request) => `restored:${request.into}`;

export function isFinished(d1, request, schema) {
  return (
    schema.some(({ of }) => of === "table meta") &&
    d1.ask(request.into, [`SELECT value FROM meta WHERE key = '${mark(request)}'`])[0].length === 1
  );
}

/** What must not come back with old data, and what devices need in order to notice that it did. */
export function finishRestore(d1, request, names) {
  const now = Date.now();
  const seconds = Math.floor(now / 1000);
  const { devices, accounts } = takenAway(d1, request, names);
  const list = (ids) => ids.map((id) => `'${id}'`).join(", ");
  d1.ask(request.into, [
    ...(devices.length > 0 ? [`UPDATE devices SET revoked_at = ${now} WHERE revoked_at IS NULL AND id IN (${list(devices)})`] : []),
    ...(accounts.length > 0 ? [`UPDATE users SET disabled = 1 WHERE id IN (${list(accounts)})`] : []),
    // Codes used since the copy would work once more.
    "DELETE FROM codes",
    "DELETE FROM pairings",
    // A device compares these numbers with the ones it has. Counting on from the copy would reach
    // numbers it has already seen with other content; the clock is ahead of them all.
    `UPDATE meta SET value = CASE key WHEN 'catalog_rev' THEN ${seconds} ELSE ${now} END WHERE key IN ('catalog_rev', 'catalog_changed_at')`,
    `UPDATE documents SET rev = ${seconds}`,
    `INSERT INTO audit (at, action, target_type, detail) VALUES (${now}, 'database.restore', 'database', '${JSON.stringify({ from: request.from })}')`,
    `INSERT INTO meta (key, value) VALUES ('${mark(request)}', ${now})`,
  ]);
  console.log(`Restored. Revoked again: ${devices.length} devices; disabled again: ${accounts.length} accounts.`);
}

/** The devices and accounts that lost their access in the damaged database, if it still answers. */
function takenAway(d1, { damaged }, names) {
  const nothing = { devices: [], accounts: [] };
  if (damaged === null || !names.includes(damaged)) return unknown(nothing);
  try {
    const [devices, accounts] = d1
      .ask(damaged, ["SELECT id FROM devices WHERE revoked_at IS NOT NULL", "SELECT id FROM users WHERE disabled = 1"])
      .map((rows) => rows.map((row) => row.id).filter((id) => ID.test(id)));
    return { devices, accounts };
  } catch (error) {
    if (error instanceof Stop) return unknown(nothing);
    throw error;
  }
}

function unknown(nothing) {
  console.log("What was revoked or disabled since the copy is not known: check Cihazlar and Kullanıcılar in the panel.");
  return nothing;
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
