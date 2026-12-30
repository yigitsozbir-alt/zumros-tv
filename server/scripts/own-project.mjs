// Ends the program in the build of another Cloudflare project, at the moment it is loaded. There
// wrangler deploys to that project's own Worker, whatever name wrangler.toml holds, and finds the
// database by its name: another project's Worker would stand on this one's database.
// Loaded first by deploy.mjs, and run by wrangler itself before it deploys (wrangler.toml, [build]).
import { readFileSync } from "node:fs";

const worker = /^name = "([\w-]+)"$/m.exec(readFileSync(new URL("../wrangler.toml", import.meta.url), "utf8"))?.[1];
const project = process.env.WRANGLER_CI_OVERRIDE_NAME || worker;
if (project !== worker) {
  console.error(`This build belongs to the project ${project}, but wrangler.toml is the one of ${worker}; stopping. Nothing was touched.`);
  process.exit(1);
}
