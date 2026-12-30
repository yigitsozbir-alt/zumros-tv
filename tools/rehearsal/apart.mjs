// Whether a rehearsal on Cloudflare is apart from the live project. Nothing here reaches the
// account: the commands that must never be given go to a copy of wrangler.mjs behind which, in
// place of wrangler, stands a script that only notes that it was called.
import { spawnSync } from "node:child_process";
import { copyFileSync, existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";

/** The ways a command can be about a database. */
export const about = (database) => [
  ["d1", "create", database, "--location", "eeur"],
  ["d1", "delete", database, "-y"],
  ["d1", "execute", database, "--remote", "--command", "SELECT 1"],
  ["d1", "export", database, "--remote", "--output", "x.sql"],
  ["d1", "migrations", "apply", database, "--remote"],
  ["d1", "time-travel", "restore", database, "--bookmark=x"],
];
const ABOUT_WORKER = [["deploy"], ["secret", "list"], ["secret", "put", "PEPPER"], ["secret", "delete", "PEPPER"]];

const NAMED = { worker: /^name = "(.+)"$/m, database: /^database_name = "(.+)"$/m };
export const renamed = (toml, worker, database) => toml.replace(NAMED.worker, `name = "${worker}"`).replace(NAMED.database, `database_name = "${database}"`);

/** What in the files a deploy goes by is not the rehearsal's own: a name, a database's id, or a way in from a domain. */
export function foreign(server, live, trial) {
  const [toml, script] = ["wrangler.toml", "scripts/deploy.mjs"].map((file) => readFileSync(join(server, file), "utf8"));
  const names = [
    ...Object.values(NAMED).map((line) => line.exec(toml)?.[1] ?? "no name"),
    ...[...`${toml}\n${script}`.matchAll(new RegExp(`"(${live}(?:-[\\w-]+)?)"`, "g"))].map(([, name]) => name),
  ];
  const elsewhere = toml.match(/^[ \t]*(\[+\s*)?["']?(database_id|routes?|custom_domain)\b.*$/gm) ?? [];
  return [...new Set(names.filter((name) => name !== trial && !name.startsWith(`${trial}-`))), ...elsewhere];
}

/**
 * Gives a copy of `shim`, the guard before wrangler, every command about the live project: how many,
 * those it did not refuse, and those that would have reached wrangler. Then one about the rehearsal's
 * own, which has to get there: `own`.
 */
export function tryLock(shim, folder, { live, trial, toml, env }) {
  const copy = join(folder, "tools/rehearsal/wrangler.mjs");
  const bin = join(folder, "server/node_modules/.bin");
  const cloud = join(folder, "cloud");
  const called = join(folder, "called");
  for (const each of [join(folder, "tools/rehearsal"), bin, cloud]) mkdirSync(each, { recursive: true });
  copyFileSync(shim, copy);
  writeFileSync(join(bin, "wrangler"), `#!/bin/sh\necho "$@" >> '${called}'\n`, { mode: 0o755 });
  const refused = ([args, settings]) => {
    writeFileSync(join(folder, "wrangler.toml"), settings);
    const answer = spawnSync(process.execPath, [copy, ...args], {
      cwd: folder,
      encoding: "utf8",
      env: { ...env, ZUMROS_CLOUD: cloud, ZUMROS_CLOUD_REAL: "1", ZUMROS_CLOUD_NAME: trial },
    });
    return answer.status !== 0 && /; refused\./.test(answer.stderr);
  };
  const reached = () => (existsSync(called) ? readFileSync(called, "utf8").trim().split("\n") : []);

  const own = renamed(toml, trial, trial);
  const tries = [
    ...[live, `${live}-backup-20260101-000000-00000000`, `${live}-restored-20260101-000000`].flatMap((database) => about(database).map((args) => [args, own])),
    ...[[live, live], [trial, live], [live, trial]].flatMap((names) => ABOUT_WORKER.map((args) => [args, renamed(toml, ...names)])),
    [["deploy", "--name", live], own],
    [["deploy", "--route", "tv.example.com/*"], own],
    [["deploy"], own.replace(/^main = .*$/m, '$&\nroutes = ["tv.example.com/*"]')],
  ];
  const past = tries.filter((each) => !refused(each)).map(([args]) => args.join(" "));
  const before = reached();
  refused([["d1", "execute", trial, "--remote", "--command", "SELECT 1"], own]);
  return { tried: tries.length, past, reached: before, own: reached().length === before.length + 1 };
}
