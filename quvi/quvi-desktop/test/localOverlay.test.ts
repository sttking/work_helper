import { describe, expect, it } from "vitest";
import { closesOverlay, insideQuery, localMode, overlayBounds, parseInside, underOverlaysIndex } from "../src/core/windowParent";

// The app's own pages drawn inside the main window (ADR o4wn7s §2 (6), ADR dwl6t2): the picker always, every other page
// while the main window is on screen — a view over the whole content area, the last child, closed by Esc, told by its
// address.

describe("which pages are drawn inside the main window", () => {
  const main = (visible: boolean, minimized: boolean, destroyed = false) => ({ isVisible: () => visible, isMinimized: () => minimized, isDestroyed: () => destroyed });

  it("the picker always; an approval only while the main window is on screen, otherwise a window of its own", () => {
    expect(localMode("main", main(false, false))).toBe("inside");
    expect(localMode("main", main(true, true))).toBe("inside");
    expect(localMode("main-if-shown", main(true, false))).toBe("inside");
    expect(localMode("main-if-shown", main(true, true))).toBe("window");
    expect(localMode("main-if-shown", main(false, false))).toBe("window");
    expect(localMode(undefined, main(true, false))).toBe("window");
    expect(localMode("main", main(true, false, true))).toBe("window");
    expect(localMode("main", null)).toBe("window");
  });
});

describe("the overlay's place", () => {
  it("covers everything under the title bar, whatever the window's screen position", () => {
    expect(overlayBounds({ x: 120, y: 80, width: 1280, height: 860 } as { width: number; height: number }, 36)).toEqual({ x: 0, y: 36, width: 1280, height: 824 });
    expect(overlayBounds({ width: 1279.6, height: 0.4 }, 0)).toEqual({ x: 0, y: 0, width: 1280, height: 0 });
    expect(overlayBounds({ width: -5, height: Number.NaN }, 0)).toEqual({ x: 0, y: 0, width: 0, height: 0 });
  });

  it("stays the last child: another view goes just below the overlays", () => {
    expect(underOverlaysIndex(3, 0)).toBe(3);
    expect(underOverlaysIndex(3, 1)).toBe(2);
    expect(underOverlaysIndex(4, 2)).toBe(2);
    expect(underOverlaysIndex(0, 0)).toBe(0);
    expect(underOverlaysIndex(1, 3)).toBe(0);
  });
});

describe("Esc", () => {
  const key = (over: Partial<Parameters<typeof closesOverlay>[0]> = {}) => ({
    type: "keyDown",
    key: "Escape",
    isAutoRepeat: false,
    isComposing: false,
    shift: false,
    control: false,
    alt: false,
    meta: false,
    ...over,
  });

  it("pressed alone closes the overlay", () => expect(closesOverlay(key())).toBe(true));

  it("not on release, a held key, an input method's composition, a modifier or another key", () => {
    for (const k of [
      key({ type: "keyUp" }),
      key({ isAutoRepeat: true }),
      key({ isComposing: true }),
      key({ shift: true }),
      key({ control: true }),
      key({ alt: true }),
      key({ meta: true }),
      key({ key: "Enter" }),
    ]) expect(closesOverlay(k), JSON.stringify(k)).toBe(false);
  });
});

describe("how the page knows it is inside", () => {
  const search = (q: Record<string, string>) => `?${new URLSearchParams(q).toString()}`;

  it("its address carries the flag and the card's largest size — the size it had as a window", () => {
    expect(insideQuery({ width: 720, height: 620.4 })).toEqual({ inside: "1", w: "720", h: "620" });
    expect(parseInside(search(insideQuery({ width: 760, height: 640 })))).toEqual({ width: 760, height: 640 });
  });

  it("a page loaded as a window of its own is not inside", () => {
    expect(parseInside("")).toBeNull();
    expect(parseInside("?inside=0&w=1&h=1")).toBeNull();
  });

  it("a size that is not a plain positive number bounds nothing", () => {
    expect(parseInside("?inside=1")).toEqual({ width: null, height: null });
    expect(parseInside("?inside=1&w=0&h=-5")).toEqual({ width: null, height: null });
    expect(parseInside("?inside=1&w=1e3&h=100px")).toEqual({ width: null, height: null });
    expect(parseInside("?inside=1&w=123456&h=480")).toEqual({ width: null, height: 480 });
  });
});
