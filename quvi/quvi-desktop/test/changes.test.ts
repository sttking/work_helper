import { describe, expect, it } from "vitest";
import { serializeToYaml } from "builder-util";
import { changesIn, parseRan, publishedChanges, ranNow } from "../src/core/changes";
import { parseLatestMac } from "../src/core/macUpdate";

// The notice after an update comes once per version, and says what the version the person had did not have.

const kept = (r: unknown) => parseRan(JSON.stringify(r));

describe("the update a start follows", () => {
  it("★ is told at the first start of a new version only, and can be read again after", () => {
    const old = ranNow(null, null, "0.6.0", 1, ["a"]).ran;
    const { ran, first } = ranNow(kept(old), null, "0.7.0", 2, ["a", "b"]);
    expect([first, ran]).toEqual([true, { version: "0.7.0", updatedAt: 2, changes: ["b"], had: ["a", "b"] }]);
    expect(ranNow(kept(ran), "0.7.0", "0.7.0", 3, ["a", "b"])).toEqual({ ran, first: false });
  });

  it("is known from the version an older app was putting in, and a first install is none", () => {
    expect(ranNow(null, "0.6.0", "0.6.0", 5, ["a"])).toMatchObject({ ran: { updatedAt: 5, changes: ["a"] }, first: true });
    expect(ranNow(null, null, "0.6.0", 5, ["a"])).toMatchObject({ ran: { updatedAt: null, changes: [] }, first: false });
    expect(ranNow(null, "0.6.1", "0.6.0", 5).first).toBe(false);
  });

  it("is not an older version put in by hand, nor lost to a file that cannot be read", () => {
    expect(ranNow(kept({ version: "0.7.0", updatedAt: 1, had: [] }), null, "0.6.0", 5).first).toBe(false);
    expect(parseRan("{")).toBeNull();
    expect(parseRan("null")).toBeNull();
  });
});

describe("what changed", () => {
  it("★ reaches a person whatever number the release got: one that skipped versions, and one whose version came out between", () => {
    const told = (had: string[], all: string[]) => ranNow(kept({ version: "0.6.2", updatedAt: 1, had }), null, "0.6.3", 2, all).ran.changes;
    expect(told(["a"], ["a", "b", "c"])).toEqual(["c", "b"]);
    expect(told(["a", "b"], ["a", "b", "c"])).toEqual(["c"]);
    expect(told(["a", "b", "c"], ["a", "b", "c"])).toEqual([]);
  });

  it("is the newest few when there is much, and not again what the first apps told without writing it down", () => {
    expect(ranNow(null, "1.0.0", "1.0.0", 1, [..."abcdefg"]).ran.changes).toEqual(["g", "f", "e", "d", "c"]);
    const { changes, had } = ranNow(kept({ version: "0.6.1", from: null, updatedAt: 1 }), null, "0.6.2", 2).ran;
    expect(changes).toEqual(had.slice(2).slice(-5).reverse());
  });
});

// Rule: SHL-C29
describe("what a waiting version brings", () => {
  const index = (all: string[]) => serializeToYaml({
    version: "1.0.0", files: [{ url: "a.zip", sha512: Buffer.alloc(64).toString("base64"), size: 1 }], releaseNotes: publishedChanges(all),
  });

  it("★ goes through the index as one line, which an app from before it still reads", () => {
    // An index that such an app refuses would keep it from ever updating again. Far more and longer sentences than there are.
    const all = Array.from({ length: 60 }, (_, i) => `${i} it's "새" 문장: 하나 # 둘 ${"가".repeat(80)}`);
    const text = index(all);
    expect(text.split("\n").filter((l) => l.startsWith("releaseNotes:"))).toHaveLength(1);
    const read = parseLatestMac(text);
    expect(read?.version).toBe("1.0.0");
    expect(changesIn(read?.notes, all.slice(0, 57))).toEqual([all[59], all[58], all[57]]);
  });

  it("is nothing for an index that does not say, or says something else", () => {
    for (const x of [undefined, null, "", "Fixes", "{}", "[1]", [{ note: "a" }]]) expect(changesIn(x, [])).toEqual([]);
  });
});
