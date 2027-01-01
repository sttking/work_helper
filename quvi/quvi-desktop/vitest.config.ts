import path from "node:path";
import { defineConfig } from "vitest/config";

export default defineConfig({
  // The contract types (./contracts), as tsconfig.json's `paths` maps them for the typecheck and the build.
  resolve: { alias: { "@contracts": path.resolve(__dirname, "contracts/src"), "@shell": path.resolve(__dirname, "src") } },
  test: { include: ["test/**/*.test.ts"], environment: "node", setupFiles: ["test/support/korean.ts"] },
});
