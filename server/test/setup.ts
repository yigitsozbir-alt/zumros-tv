import { applyD1Migrations } from "cloudflare:test";
import { env } from "cloudflare:workers";
import { afterEach, beforeAll, vi } from "vitest";
import { setClock } from "../src/clock";

// Each test file gets its own storage; the schema is applied once per file.
beforeAll(async () => {
  await applyD1Migrations(env.DB, env.TEST_MIGRATIONS);
});

afterEach(() => {
  setClock(undefined);
  vi.restoreAllMocks();
});
