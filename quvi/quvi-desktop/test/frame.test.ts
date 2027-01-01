import { describe, expect, it } from "vitest";
import { AltTap, contrast, inkOn, parseGround, TITLE_BAR, underTitleBar } from "../src/core/frame";
import { scaleRect } from "../src/core/viewRect";

// Rule: SHL-C23
describe("the title bar and the page under it", () => {
  it("the page starts under the bar, and has the whole window in full screen", () => {
    expect(underTitleBar({ width: 1280, height: 860 }, false)).toEqual({ x: 0, y: TITLE_BAR, width: 1280, height: 860 - TITLE_BAR });
    expect(underTitleBar({ width: 1280, height: 860 }, true)).toEqual({ x: 0, y: 0, width: 1280, height: 860 });
    expect(underTitleBar({ width: 200, height: 10 }, false).height).toBe(0);
  });

  it("a view the page places is as far down as the page is, at any zoom", () => {
    expect(scaleRect({ x: 10, y: 20, width: 100, height: 50 }, 2, 36)).toEqual({ x: 20, y: 76, width: 200, height: 100 });
  });

  it("the window's buttons can be read on any ground a page gives", () => {
    for (let r = 0; r < 256; r += 15) for (let g = 0; g < 256; g += 15) for (let b = 0; b < 256; b += 15) {
      const ground = [r, g, b] as const;
      expect(contrast(ground, inkOn(ground)), String(ground)).toBeGreaterThan(3);
    }
  });

  it("takes an opaque computed colour only", () => {
    expect(parseGround("rgb(30, 30, 30)")).toEqual([30, 30, 30]);
    for (const c of ["rgba(0, 0, 0, 0)", "rgb(300, 0, 0)", "#fff", "red", "", null, 7]) expect(parseGround(c), String(c)).toBeNull();
  });
});

describe("Alt alone shows the menu", () => {
  const key = (type: string, code: string, o: object = {}) => ({ type, code, isAutoRepeat: false, shift: false, control: false, meta: false, ...o });

  it("pressed and let go, held or not", () => {
    const t = new AltTap();
    expect([t.feed(key("keyDown", "AltLeft")), t.feed(key("keyUp", "AltLeft"))]).toEqual([false, true]);
    t.feed(key("keyDown", "AltLeft"));
    t.feed(key("keyDown", "AltLeft", { isAutoRepeat: true }));
    expect(t.feed(key("keyUp", "AltLeft"))).toBe(true);
  });

  it("not as part of a shortcut, after another window took the key, or for 한/영", () => {
    const t = new AltTap();
    t.feed(key("keyDown", "AltLeft"));
    t.feed(key("keyDown", "KeyD"));
    t.feed(key("keyUp", "KeyD"));
    expect(t.feed(key("keyUp", "AltLeft"))).toBe(false);
    t.feed(key("keyDown", "AltLeft"));
    t.reset();
    expect(t.feed(key("keyUp", "AltLeft"))).toBe(false);
    t.feed(key("keyDown", "AltRight"));
    expect(t.feed(key("keyUp", "AltRight"))).toBe(false);
  });
});
