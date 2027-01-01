// Purpose: boundary — the installer's look hangs on electron-builder's own NSIS script. A new version of it that moved one of these
// would still build, and show its own windows again or ask twice.
// Rule: SHL-C32
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";

const root = join(import.meta.dirname, "..");
const read = (...p: string[]) => readFileSync(join(root, ...p), "utf8").replaceAll("\r\n", "\n");
const nsis = (f: string) => read("node_modules/app-builder-lib/templates/nsis", f);

describe("the seams of electron-builder's one-click script", () => {
  it("SpiderBanner's window is drawn only when it is not silent, and customCheckAppRunning is next", () => {
    const section = nsis("installSection.nsh");
    const banner = section.lastIndexOf("SpiderBanner::Show");
    expect(banner).toBeGreaterThan(section.indexOf("${IfNot} ${Silent}\n    !ifdef HEADER_ICO"));
    expect(section.indexOf("!insertmacro CHECK_APP_RUNNING", banner)).toBeLessThan(section.indexOf("!insertmacro uninstallOldVersion"));
    const check = nsis("include/allowOnlyOneInstallerInstance.nsh");
    expect(check).toMatch(/!ifmacrodef customCheckAppRunning\n\s*!insertmacro customCheckAppRunning\n\s*!else\n\s*!insertmacro IS_POWERSHELL_AVAILABLE\n\s*!insertmacro _CHECK_APP_RUNNING\n/);
  });

  it("the uninstaller starts with check64BitAndSetRegView, asks only when not silent, and then calls customUnInit", () => {
    const init = /Function un\.onInit\n([\s\S]*?)\nFunctionEnd/.exec(nsis("uninstaller.nsh"))![1]!;
    const order = ["!insertmacro check64BitAndSetRegView", "${If} ${Silent}", "call un.checkAppRunning", "${else}", "MessageBox MB_OKCANCEL", "!insertmacro customUnInit"].map((x) => init.indexOf(x));
    expect(order).toEqual([...order].sort((a, b) => a - b));
    expect(order[0]).toBeGreaterThan(-1);
    expect(nsis("installer.nsi").indexOf("!insertmacro customHeader")).toBeLessThan(nsis("installer.nsi").indexOf('!include "uninstaller.nsh"'));
    // What the replacement does in its place on the one architecture that is built.
    expect(nsis("common.nsh")).toContain("!macro check64BitAndSetRegView");
  });
});

it("the installer's colours are the console's", () => {
  const tokens = read("../quvi-web/frontend/src/styles/tokens.css");
  const [light, dark] = [/\n:root \{([\s\S]*?)\n\}/, /:root\[data-theme='dark'\] \{([\s\S]*?)\n\}/].map((re) => re.exec(tokens)![1]!) as [string, string];
  const script = read("installer/installer.nsh");
  const used = (name: string) => "#" + new RegExp(`!define Q_${name} "([0-9A-F]{6})"`).exec(script)![1]!.toLowerCase();
  const token = (sheet: string, name: string) => new RegExp(`--${name}: (#[0-9a-f]{6});`).exec(sheet)![1];
  for (const [scheme, sheet] of [["LIGHT", light], ["DARK", dark]] as const) {
    for (const [name, t] of [["GROUND", "fill-ground"], ["TEXT", "text-primary"], ["SECONDARY", "text-secondary"], ["TRACK", "fill-surface-alt"]] as const) {
      expect(used(`${scheme}_${name}`), `${scheme} ${name}`).toBe(token(sheet, t));
    }
  }
  expect(used("BRAND")).toBe(token(light, "fill-brand"));
});
