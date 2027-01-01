import { describe, expect, it } from "vitest";
import { FIND_BAR, findBarBounds, findKey, Tally } from "../src/core/find";
import { TITLE_BAR } from "../src/core/frame";
import { panelBounds } from "../src/core/panel";

const key = (k: string, o: Partial<Parameters<typeof findKey>[0]> = {}) =>
  findKey({ key: k, shiftKey: false, ctrlKey: false, altKey: false, metaKey: false, isComposing: false, ...o });

describe("a key in the find bar", () => {
  it("goes on, back and out", () => {
    expect([key("Enter"), key("Enter", { shiftKey: true }), key("Escape"), key("a")]).toEqual(["next", "previous", "close", null]);
  });

  it("is the input method's while a syllable is composed", () => {
    expect([key("Enter", { isComposing: true }), key("Escape", { isComposing: true })]).toEqual([null, null]);
  });
});

describe("what the page answers", () => {
  const answer = (requestId: number, activeMatchOrdinal: number, matches: number, finalUpdate = true) => ({ requestId, activeMatchOrdinal, matches, finalUpdate });

  it("counts only for the newest request", () => {
    const t = new Tally();
    t.asked(1);
    t.asked(2);
    expect(t.answered(answer(1, 1, 9))).toBeNull();
    expect(t.answered(answer(2, 1, 3))).toEqual({ active: 1, matches: 3 });
    t.clear();
    expect(t.answered(answer(2, 1, 3))).toBeNull();
  });

  it("is none only once every frame has been counted", () => {
    const t = new Tally();
    t.asked(1);
    expect(t.answered(answer(1, 0, 0, false))).toBeNull();
    expect(t.answered(answer(1, 0, 0))).toEqual({ active: 0, matches: 0 });
  });
});

describe("the bar's place", () => {
  it("is the upper right under the title bar, clear of the ask panel", () => {
    const content = { width: 1280, height: 860 };
    const bar = findBarBounds(content, TITLE_BAR);
    expect(bar).toEqual({ x: 1280 - FIND_BAR.width, y: TITLE_BAR, ...FIND_BAR });
    expect(bar.y + bar.height).toBeLessThanOrEqual(panelBounds(content, TITLE_BAR, 300).y);
  });

  it("stays in a narrow window", () => {
    expect(findBarBounds({ width: 300, height: 400 }, 0)).toEqual({ x: 0, y: 0, width: 300, height: FIND_BAR.height });
  });
});
