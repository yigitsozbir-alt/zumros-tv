// Applies the D1 migrations, deploys the Worker, and creates PEPPER and SOURCE_KEY once.
// Run by Cloudflare's Git build (docs/deployment.md §4). The keys are generated here and
// written straight to Cloudflare; they are never printed. An existing key is never replaced:
// a new PEPPER breaks every password and a new SOURCE_KEY makes every stored source unreadable.
import { spawnSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { fileURLToPath } from "node:url";

const wrangler =
  process.env.ZUMROS_WRANGLER ??
  fileURLToPath(new URL("../node_modules/.bin/wrangler", import.meta.url));
const GENERATED_KEYS = ["PEPPER", "SOURCE_KEY"];
const DATABASE = "zumros-tv";

function step(args, { input, capture = false } = {}) {
  const result = spawnSync(wrangler, args, {
    input,
    encoding: "utf8",
    stdio: [input === undefined ? "inherit" : "pipe", capture ? "pipe" : "inherit", "inherit"],
  });
  if (result.status !== 0) {
    console.error(`wrangler ${args.slice(0, 2).join(" ")} failed; stopping.`);
    process.exit(1);
  }
  return result.stdout;
}

const migrate = () => step(["d1", "migrations", "apply", DATABASE, "--remote"]);

let databases;
try {
  databases = JSON.parse(step(["d1", "list", "--json"], { capture: true })).map((database) => database.name);
} catch {
  console.error("Could not read the account's database names; stopping.");
  process.exit(1);
}

// The new code reads the new columns from its first request, so the schema goes first.
// Migrations only add to it, so the running code keeps working in between.
if (databases.includes(DATABASE)) migrate();

// wrangler deploy creates the D1 database on the first run (automatic provisioning).
step(["deploy"]);

let existing;
try {
  existing = new Set(JSON.parse(step(["secret", "list", "--format", "json"], { capture: true })).map((s) => s.name));
} catch {
  console.error("Could not read the Worker's secret names; stopping.");
  process.exit(1);
}

for (const name of GENERATED_KEYS) {
  if (existing.has(name)) {
    console.log(`${name}: already set, kept.`);
    continue;
  }
  step(["secret", "put", name], { input: randomBytes(32).toString("base64") });
  console.log(`${name}: created.`);
}

if (!databases.includes(DATABASE)) migrate();
