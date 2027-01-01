// boundary — a grant holds for its place, conversation and person and no longer than it may, and nothing but the person's press
// makes one.
//
// Rule: PCF-I18, PCF-I19, PCF-I21, PCF-C5, BND-A3
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { type Grant, grantFor, type GrantRules, inGranted, tooWide } from "../src/core/pcGrants";
import { NO_POLICY } from "../src/core/pcFileArgs";
import { PcGrants } from "../src/main/pcFiles/pcGrants";

const g = (path: string, o: Partial<Grant> = {}): Grant => ({
  id: "g", place: { path }, kind: "folder", subfolders: true, scope: "conversation", changes: false, conversation: "c", at: 0, until: null, ...o,
});
const file = (finalPath: string, ids: string[] | null = null) => ({ finalPath: "\\\\?\\" + finalPath, names: [], ids, folder: false });
const folder = (finalPath: string, ids: string[] | null = null) => ({ ...file(finalPath, ids), folder: true });

describe("what a grant covers", () => {
  it.each([
    ["a file under it", g("D:\\일"), file("d:\\일\\a\\b.txt"), true],
    ["a name that only begins the same", g("D:\\일"), file("D:\\일정\\b.txt"), false],
    ["a file in a subfolder it leaves out", g("D:\\일", { subfolders: false }), file("D:\\일\\a\\b.txt"), false],
    ["a file directly in it", g("D:\\일", { subfolders: false }), file("D:\\일\\b.txt"), true],
    ["a subfolder it leaves out", g("D:\\일", { subfolders: false }), folder("D:\\일\\a"), false],
    ["the one file", g("D:\\일\\b.txt", { kind: "file" }), file("D:\\일\\b.txt"), true],
    ["what is under a folder that took the file's name", g("D:\\일\\b", { kind: "file" }), file("D:\\일\\b\\c"), false],
    ["another folder by that name", g("D:\\일", { place: { path: "D:\\일", id: "1" } }), file("D:\\일\\b.txt", ["9", "2"]), false],
    ["a disk that no longer tells who is who", g("D:\\일", { place: { path: "D:\\일", id: "1" } }), file("D:\\일\\b.txt"), false],
    ["the one file saved anew by its program", g("D:\\일\\b.txt", { kind: "file", place: { path: "D:\\일\\b.txt", id: "1" } }), file("D:\\일\\b.txt", ["new", "1"]), true],
  ])("%s", (_what, grant, f, is) => {
    expect(grantFor(f, [grant]) !== null).toBe(is);
  });

  it("is not reached by a path that climbs out", () => {
    expect(inGranted("D:\\일\\..\\인사\\a", [g("D:\\일")])).toBe(false);
  });

  it("is never a drive or the whole home", () => {
    const pc = { home: "C:\\Users\\kim", homes: "C:\\Users", appData: "", system: [], ownNames: [] };
    expect(["C:\\", "C:\\Users", "c:\\users\\KIM\\", "C:\\Users\\kim\\Desktop", "D:\\일"].map((p) => tooWide(p, true, pc))).toEqual([true, true, true, false, false]);
  });
});

describe("the grants kept on this PC", () => {
  let dir: string;
  beforeEach(() => void (dir = mkdtempSync(join(tmpdir(), "pc-grants-"))));
  afterEach(() => rmSync(dir, { recursive: true, force: true }));

  const DAY = 86_400_000;
  const rules = (o: Partial<GrantRules> = {}): GrantRules => ({ ...NO_POLICY.grant, ...o });
  const place = (path: string, conversation = "c", scope: Grant["scope"] = "conversation") =>
    ({ place: { path }, kind: "folder", subfolders: true, scope, changes: false, conversation, title: "" }) as const;
  function setup() {
    const at = { now: 1_000, who: "me" as string | null };
    const ended = vi.fn();
    const replaced = vi.fn();
    const make = () => new PcGrants({ file: join(dir, "pc-grants.json"), who: () => at.who, ended, replaced, now: () => at.now });
    return { at, ended, replaced, make, grants: make() };
  }

  it("holds for its own conversation, a standing one for all, after a restart too", () => {
    const s = setup();
    s.grants.add(place("D:\\a"), rules());
    s.grants.add(place("D:\\b", "c", "standing"), rules());
    const paths = (c: string) => s.make().of(c, rules()).map((x) => x.place.path);
    expect(paths("c")).toEqual(["D:\\a", "D:\\b"]);
    expect(paths("d")).toEqual(["D:\\b"]);
  });

  it("is nothing to another person who signs in, or to nobody", () => {
    const s = setup();
    s.grants.add(place("D:\\b", "c", "standing"), rules());
    for (const who of ["you", null]) {
      s.at.who = who;
      expect(s.grants.of("c", rules())).toEqual([]);
    }
    expect(() => s.grants.add(place("D:\\b"), rules())).toThrow();
  });

  it("ends by its time, by a shorter one the deployment sets later, and never lasts longer by a later rule", () => {
    const s = setup();
    const a = s.grants.add(place("D:\\a", "c", "standing"), rules({ standingDays: 10 }));
    s.at.now += 9 * DAY;
    expect(s.grants.of("c", rules({ standingDays: null }))).toHaveLength(1);
    expect(s.grants.of("c", rules({ standingDays: 5 }))).toEqual([]);
    expect(s.ended).toHaveBeenCalledWith(expect.objectContaining({ id: a.id }), "expired");
    s.grants.add(place("D:\\a", "c", "standing"), rules({ standingDays: 10 }));
    s.at.now += 10 * DAY;
    expect(s.grants.of("c", rules())).toEqual([]);
  });

  it("ends when the deployment allows no standing one, and then none can be made", () => {
    const s = setup();
    const a = s.grants.add(place("D:\\a", "c", "standing"), rules());
    expect(s.grants.of("c", rules({ standingAllowed: false }))).toEqual([]);
    expect(s.ended).toHaveBeenCalledWith(expect.objectContaining({ id: a.id }), "deployment");
    expect(() => s.grants.add(place("D:\\a", "c", "standing"), rules({ standingAllowed: false }))).toThrow();
  });

  it("ends when withdrawn or when its conversation is gone", () => {
    const s = setup();
    const a = s.grants.add(place("D:\\a"), rules());
    s.grants.add(place("D:\\b", "d"), rules());
    expect(s.grants.withdraw({ path: "d:\\A\\" }, "asked")).toHaveLength(1);
    expect(s.grants.holds(a.id)).toBe(false);
    s.grants.gone(["d"]);
    expect(s.grants.all()).toEqual([]);
  });

  it("ends a standing one the person withdrew in a conversation, and tells the former of a place granted anew", () => {
    const s = setup();
    const a = s.grants.add(place("D:\\a", "c", "standing"), rules());
    s.grants.withdrawn(["g-other", a.id]);
    expect(s.grants.all()).toEqual([]);
    expect(s.ended).toHaveBeenCalledWith(expect.objectContaining({ id: a.id }), "asked");

    const first = s.grants.add(place("D:\\b"), rules());
    s.grants.add({ ...place("D:\\b"), changes: true }, rules());
    expect(s.replaced.mock.calls.map(([x]) => x.id)).toEqual([first.id]);
  });

  it("offers to keep a place open once, at its third time", () => {
    const s = setup();
    const third = () => s.grants.thirdTime("D:\\a");
    s.grants.add(place("D:\\a", "1"), rules());
    expect(third()).toBe(false);
    s.grants.add(place("D:\\a", "2"), rules());
    expect(third()).toBe(true);
    s.grants.offeredStanding(["D:\\a"]);
    expect(third()).toBe(false);
  });

  it("opens nothing by a list that is broken", () => {
    writeFileSync(join(dir, "pc-grants.json"), '{"grants":[{"id":"g","place":{"path":"C:\\\\"},"who":"me","scope":"conversation"}],"given":[],"declined":[]}');
    expect(setup().grants.of("c", rules())).toEqual([]);
  });
});
