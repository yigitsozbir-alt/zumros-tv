import { cloudflareTest, readD1Migrations } from "@cloudflare/vitest-plugin";
import { defineConfig } from "vitest/config";

// Obviously fake secrets: base64 of "test-pepper-test-pepper-test-pep" and of
// "test-source-key-test-source-key!". Real values live only in Worker secrets.
export const TEST_SECRETS = {
  PEPPER: "dGVzdC1wZXBwZXItdGVzdC1wZXBwZXItdGVzdC1wZXA=",
  SOURCE_KEY: "dGVzdC1zb3VyY2Uta2V5LXRlc3Qtc291cmNlLWtleSE=",
  BOOTSTRAP_TOKEN: "test-bootstrap-token-not-a-secret-0000",
};

export default defineConfig(async () => {
  const migrations = await readD1Migrations(new URL("./migrations", import.meta.url).pathname);
  return {
    plugins: [
      cloudflareTest({
        wrangler: { configPath: "./wrangler.toml" },
        miniflare: {
          // The real panel is built into ../admin/dist; tests serve a stand-in page.
          assets: {
            directory: "./test/assets",
            binding: "ASSETS",
            not_found_handling: "single-page-application",
          },
          bindings: { ...TEST_SECRETS, TEST_MIGRATIONS: migrations },
        },
      }),
    ],
    test: {
      setupFiles: ["./test/setup.ts"],
      // scripts/ runs under Node, not workerd; `npm run test:deploy` covers it.
      include: ["test/**/*.test.ts"],
    },
  };
});
