import { readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, it } from "vitest";
import type { ShellLocalPage } from "../src/shared/local";

// invariant: every window with which the app asks can be read by the voice and has its buttons marked there. That goes through the script all
// pages share, so a page without it is a window the voice knows nothing of.
// Rule: QAP-C36

/** A page that is added has to be put here, or this does not compile. */
const PAGES: Record<ShellLocalPage, true> = {
  approval: true, prompt: true, login: true, message: true, secret: true, seal: true, stepup: true, "remote-picker": true, "pc-files": true, "pc-grant": true, "pc-look": true, "pc-use-grant": true,
};
const source = (path: string) => readFileSync(join(__dirname, "..", path), "utf8");

it.each(Object.keys(PAGES))("%s answers what the voice asks of it", (page) => {
  expect(source(`src/renderer/${page}.ts`)).toMatch(/from "\.\/dom"/);
  expect(source(`static/${page}.html`)).toMatch(/<main[\s>][\s\S]*<button/);
});

it("the shared script is what answers", () => {
  expect(source("src/renderer/dom.ts")).toMatch(/import \{ answer \} from "\.\/eye"/);
});
