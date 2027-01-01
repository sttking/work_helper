// invariant — what stood in a file is on the disk, checked, before the file may change; one version a turn; an undo keeps what it
// replaces; nothing is removed unless a limit is set.
//
// Rule: PCF-I10, PCF-I11
import { createHash } from "node:crypto";
import fs from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { besideName, saveStep, WAIT_FOR_PROGRAM_MS } from "../src/core/pcSave";
import { KeptVersions, NotKept } from "../src/main/pcFiles/keptVersions";

let dir: string;
let now: Date;
let kept: KeptVersions;
const at = (turn: string, place = "D:\\work\\매출.xlsx") => ({ place, conversation: "c1", turn });
const text = (s: string): Buffer => Buffer.from(s);
const sha = (s: string): string => createHash("sha256").update(s).digest("hex");

beforeEach(async () => {
  dir = await fs.mkdtemp(path.join(os.tmpdir(), "kept-"));
  now = new Date("2026-12-27T00:00:00Z");
  kept = new KeptVersions(path.join(dir, "versions"), () => (now = new Date(now.getTime() + 1000)));
});
afterEach(() => fs.rm(dir, { recursive: true, force: true }));

describe("kept versions", () => {
  it("gives back exactly what stood", async () => {
    const v = await kept.keep(at("t1"), text("before"));
    const back = await kept.content(v.id);
    expect(back.content.toString()).toBe("before");
    expect(back.version.place).toBe("D:\\work\\매출.xlsx");
  });

  it("keeps the version from before the turn, however often the turn saves", async () => {
    const [a, twin] = await Promise.all([kept.keep(at("t1"), text("before")), kept.keep(at("t1", "d:\\WORK\\매출.xlsx"), text("before"))]);
    kept.changed(at("t1"), sha("half done"));
    const b = await kept.keep(at("t1", "d:\\WORK\\매출.xlsx"), text("half done"));
    expect([twin.id, b.id]).toEqual([a.id, a.id]);
    await kept.keep(at("t2"), text("after t1"));
    expect(await kept.of("D:\\work\\매출.xlsx")).toHaveLength(2);
    expect((await kept.content(a.id)).content.toString()).toBe("before");
  });

  it("keeps what the person typed between two saves of one turn", async () => {
    const a = await kept.keep(at("t1"), text("before"));
    kept.changed(at("t1"), sha("half done"));
    const b = await kept.keep(at("t1"), text("half done, and typed"));
    expect(b.id).not.toBe(a.id);
    expect((await kept.content(b.id)).content.toString()).toBe("half done, and typed");
  });

  it("keeps what an undo replaces, in the same turn too", async () => {
    await kept.keep(at("t1"), text("before"));
    await kept.keepBeforeUndo(at("t1"), text("after"));
    expect(await kept.of("D:\\work\\매출.xlsx")).toHaveLength(2);
  });

  it("refuses the change when it cannot keep", async () => {
    await fs.writeFile(path.join(dir, "file"), "");
    await expect(new KeptVersions(path.join(dir, "file", "x")).keep(at("t1"), text("before"))).rejects.toBeInstanceOf(NotKept);
    const blocked = new KeptVersions(path.join(dir, "file"));
    await expect(blocked.keepBeforeUndo(at("t1"), text("before"))).rejects.toBeInstanceOf(NotKept);
  });

  it("does not give back a version that was changed on the disk", async () => {
    const v = await kept.keep(at("t1"), text("before"));
    await fs.writeFile(path.join(dir, "versions", `${v.id}.kept`), "other");
    await expect(kept.content(v.id)).rejects.toThrow("손상");
    await expect(kept.content("../../x")).rejects.toThrow("없어요");
  });

  it("removes only what is over a limit someone set", async () => {
    for (const t of ["t1", "t2", "t3"]) await kept.keep(at(t), text(t));
    expect(await kept.prune({})).toBe(0);
    expect(await kept.prune({ count: 2 })).toBe(1);
    const left = await kept.of("D:\\work\\매출.xlsx");
    expect(left.map((v) => v.turn)).toEqual(["t3", "t2"]);
    now = new Date("2027-03-01T00:00:00Z");
    expect(await kept.prune({ days: 30 })).toBe(2);
  });
});

describe("a save on a file someone may have open", () => {
  const s = { heldByProgram: false, waitedMs: 0, readAs: "a", standsAs: "a" };

  it("replaces only the content that was read", () => {
    expect(saveStep(s)).toEqual({ do: "replace" });
    expect(saveStep({ ...s, standsAs: "b" })).toEqual({ do: "read-again" });
    expect(saveStep({ ...s, standsAs: "b", samePart: true })).toEqual({ do: "beside" });
  });

  it("waits ten minutes for the program, then goes beside it", () => {
    expect(saveStep({ ...s, heldByProgram: true })).toEqual({ do: "wait" });
    expect(saveStep({ ...s, heldByProgram: true, waitedMs: WAIT_FOR_PROGRAM_MS })).toEqual({ do: "beside" });
  });

  it("finds a free name beside the file", () => {
    const taken = new Set(["D:\\a\\매출 (수정본).xlsx"]);
    expect(besideName("D:\\a\\매출.xlsx", "수정본", (p) => taken.has(p))).toBe("D:\\a\\매출 (수정본 2).xlsx");
  });
});
