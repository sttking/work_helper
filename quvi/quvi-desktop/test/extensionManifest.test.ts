import { describe, expect, it } from "vitest";
import { parseManifest } from "../scripts/extensionManifest.mts";

// What an extension may hand the shell's build: its modules and page scripts, inside its own directory, under names that
// are not the shell's — so an extension's page or preload can never take the place of an approval window or the local bridge.

const taken = { pages: ["approval", "login"], preloads: ["web", "local", "extension"] };

describe("an extension's build manifest", () => {
  it("takes the modules, pages, preloads, static directory and externals it names", () => {
    expect(
      parseManifest(
        { main: "src/main/extensions.ts", preload: "src/preload/extension.ts", pages: { target: "src/renderer/target.ts" }, preloads: { workspace: "src/preload/workspace.ts" }, static: "static", external: ["ssh2"] },
        taken,
      ),
    ).toEqual({
      main: "src/main/extensions.ts",
      preload: "src/preload/extension.ts",
      pages: { target: "src/renderer/target.ts" },
      preloads: { workspace: "src/preload/workspace.ts" },
      static: "static",
      external: ["ssh2"],
    });
    expect(parseManifest({}, taken)).toEqual({ pages: {}, preloads: {}, external: [] });
  });

  it("refuses a page or preload that has the shell's name", () => {
    expect(() => parseManifest({ pages: { approval: "a.ts" } }, taken)).toThrow(/shell's own/);
    expect(() => parseManifest({ preloads: { web: "a.ts" } }, taken)).toThrow(/shell's own/);
    expect(() => parseManifest({ preloads: { extension: "a.ts" } }, taken)).toThrow(/shell's own/);
  });

  it("refuses a path that leaves the extension's directory, and names that are not file-safe", () => {
    for (const bad of ["../x.ts", "a/../../x.ts", "/etc/x.ts", "C:\\x.ts", ""]) {
      expect(() => parseManifest({ main: bad }, taken)).toThrow();
      expect(() => parseManifest({ pages: { target: bad } }, taken)).toThrow();
    }
    expect(() => parseManifest({ pages: { "../evil": "a.ts" } }, taken)).toThrow(/not a name/);
    expect(() => parseManifest({ pages: { Target: "a.ts" } }, taken)).toThrow(/not a name/);
  });

  it("refuses a key it does not know and a malformed value", () => {
    expect(() => parseManifest({ mian: "a.ts" }, taken)).toThrow(/unknown key/);
    expect(() => parseManifest({ external: "ssh2" }, taken)).toThrow(/external/);
    expect(() => parseManifest([], taken)).toThrow();
    expect(() => parseManifest({ pages: [] }, taken)).toThrow();
  });
});
