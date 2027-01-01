import { describe, expect, it } from "vitest";
import { cornerBounds, goesToPanel, Line, panelBounds, parseHeight, pressesByShortcut, Settled, SETTLE_MS } from "../src/core/panel";
import { localMode, panelQuery, parseInside } from "../src/core/windowParent";

// Purpose (invariant): an ask of the app that comes up by itself leaves the conversation usable — it stands clear of the
// screen's head row and of the composer, one at a time — and nothing the person was doing already answers it.

describe("where the panel stands", () => {
  const BAR = 36;
  const HEAD_ROW = 54;

  it("clear of the head row and of the composer, however high its content", () => {
    for (const height of [120, 480, 5000]) {
      const b = panelBounds({ width: 1280, height: 820 }, BAR, height);
      expect(b.y).toBeGreaterThanOrEqual(BAR + HEAD_ROW);
      expect(b.y + b.height).toBeLessThanOrEqual(820 - 200);
      expect(b.x + b.width).toBeLessThan(1280);
    }
    expect(panelBounds({ width: 1280, height: 820 }, BAR, 160).height).toBe(160);
  });

  it("stays inside a window too small for it, and usable in a low one", () => {
    const low = panelBounds({ width: 400, height: 400 }, BAR, 600);
    expect(low.x).toBeGreaterThanOrEqual(0);
    expect(low.height).toBeGreaterThanOrEqual(180);
    expect(low.y + low.height).toBeLessThanOrEqual(400);
    const none = panelBounds({ width: 20, height: 60 }, BAR, 600);
    expect(Math.min(none.width, none.height)).toBeGreaterThanOrEqual(0);
  });

  it("with no main window on screen, in the corner of the work area it was given", () => {
    const b = cornerBounds({ x: 1920, y: 40, width: 1920, height: 1000 }, 2000);
    expect(b.x + b.width).toBeLessThanOrEqual(3840);
    expect(b.y).toBeGreaterThanOrEqual(40);
    expect(b.height).toBeLessThanOrEqual(800);
  });

  it("inside only while the main window is on screen, and its page is no dialog over it", () => {
    const main = (visible: boolean, minimized: boolean) => ({ isVisible: () => visible, isMinimized: () => minimized, isDestroyed: () => false });
    expect(localMode("panel", main(true, false))).toBe("inside");
    expect(localMode("panel", main(true, true))).toBe("window");
    expect(localMode("panel", main(false, false))).toBe("window");
    expect(parseInside(`?${new URLSearchParams(panelQuery(false))}`)).toBeNull();
  });

  it("takes only a plain height from the page", () => {
    expect(parseHeight(160.5)).toBe(160.5);
    for (const bad of [0, -1, Number.NaN, Number.POSITIVE_INFINITY, 1e9, "160", null, {}]) expect(parseHeight(bad)).toBeNull();
  });
});

describe("several asks in one place", () => {
  it("the oldest is shown, and each keeps its own turn", () => {
    const l = new Line<string>();
    expect(l.front).toBeNull();
    for (const x of ["a", "b", "c"]) l.add(x);
    expect(l.front).toBe("a");
    l.remove("a");
    expect(l.front).toBe("b");
    expect(l.all).toEqual(["b", "c"]);
  });

  it("one that waits on the browser lets those that can be answered here go first, later ones too, and then comes back", () => {
    const l = new Line<string>();
    l.add("step-up");
    l.aside("step-up");
    expect(l.front).toBe("step-up");
    l.add("command");
    expect(l.front).toBe("command");
    l.remove("command");
    expect(l.front).toBe("step-up");
    l.remove("step-up");
    l.aside("step-up"); // gone already
    expect(l.all).toEqual([]);
  });
});

describe("a press that was not meant for the panel", () => {
  it("counts only once the panel has stood still, and going on pressing starts the wait again", () => {
    const s = new Settled();
    expect(s.counts(0)).toBe(false); // not shown yet
    s.shown(1000);
    expect(s.counts(1000 + SETTLE_MS - 1)).toBe(false);
    expect(s.counts(1000 + SETTLE_MS + 100)).toBe(false);
    expect(s.counts(1000 + 2 * SETTLE_MS + 100)).toBe(true);
    s.shown(5000); // the next ask in the same place
    expect(s.counts(5100)).toBe(false);
  });

  it("a shortcut on Space or Enter presses no button; the keys alone do", () => {
    const key = (key: string, over = {}) => ({ type: "keyDown", key, shift: false, control: false, alt: false, meta: false, ...over });
    expect(pressesByShortcut(key(" ", { control: true, shift: true }))).toBe(true);
    expect(pressesByShortcut(key("Enter", { meta: true }))).toBe(true);
    expect(pressesByShortcut(key(" "))).toBe(false);
    expect(pressesByShortcut(key("c", { control: true }))).toBe(false);
    expect(goesToPanel(key("F6"))).toBe(true);
    expect(goesToPanel(key("F6", { control: true }))).toBe(false);
  });
});
