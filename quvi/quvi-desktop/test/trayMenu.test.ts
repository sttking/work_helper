import { describe, expect, it } from "vitest";
import { CARD_WIDTH, type Item, placeMenu, rowsOf, SHADOW, step } from "../src/core/trayMenu";

// Purpose: invariant — the menu the app draws has every row the system's would, and the row chosen is the one shown.
// Rule: SHL-C31
const item = (label: string, o: Partial<Item> = {}): Item => ({ label, type: "normal", enabled: true, visible: true, checked: false, ...o });
const line = item("", { type: "separator" });

describe("the rows of the tray's menu", () => {
  it("has every item at every depth, and each id is that item", () => {
    const flag = item("물어봤어야 해요");
    const call = item("server1 — df -h", { submenu: { items: [flag] } });
    const quit = item("종료", { id: "quit" });
    const { rows, byId } = rowsOf([item("열기"), line, item("최근", { submenu: { items: [call] } }), line, quit]);
    expect(rows.map((r) => (r.separator ? "—" : r.label))).toEqual(["열기", "—", "최근", "—", "종료"]);
    const flagRow = rows[2]!.rows![0]!.rows![0]!;
    expect(byId.get(flagRow.id)).toBe(flag);
    expect(byId.get(rows[4]!.id)).toBe(quit);
    expect(rows[4]!.name).toBe("quit");
    expect(new Set(byId.keys()).size).toBe(byId.size);
  });

  it("says which rows cannot be chosen and which are on", () => {
    const { rows } = rowsOf([item("없음", { enabled: false }), item("켬", { type: "checkbox", checked: true })]);
    expect(rows.map((r) => [r.enabled, r.checked])).toEqual([[false, null], [true, true]]);
  });

  it("shows no hidden item, and no line at an end or beside another", () => {
    const { rows } = rowsOf([line, item("가"), line, item("숨김", { visible: false }), line, item("나"), line]);
    expect(rows.map((r) => (r.separator ? "—" : r.label))).toEqual(["가", "—", "나"]);
  });
});

describe("where the menu stands", () => {
  const card = (b: { x: number; y: number; width: number; height: number }) => ({ left: b.x + SHADOW, top: b.y + SHADOW, right: b.x + b.width - SHADOW, bottom: b.y + b.height - SHADOW });
  // A 1920×1080 screen with a taskbar of 48 on each side in turn, and a second screen left of and above the first.
  const cases = {
    "taskbar below": { area: { x: 0, y: 0, width: 1920, height: 1032 }, at: { x: 1700, y: 1056 }, up: true },
    "taskbar above": { area: { x: 0, y: 48, width: 1920, height: 1032 }, at: { x: 1700, y: 20 }, up: false },
    "taskbar on the left": { area: { x: 48, y: 0, width: 1872, height: 1080 }, at: { x: 20, y: 1000 }, up: true },
    "taskbar on the right": { area: { x: 0, y: 0, width: 1872, height: 1080 }, at: { x: 1900, y: 1000 }, up: true },
    "a taskbar that hides": { area: { x: 0, y: 0, width: 1920, height: 1080 }, at: { x: 1700, y: 1060 }, up: true },
    "a screen left and above": { area: { x: -1280, y: -400, width: 1280, height: 680 }, at: { x: -30, y: 300 }, up: true },
    "a low screen": { area: { x: 0, y: 0, width: 800, height: 400 }, at: { x: 790, y: 420 }, up: true },
  };
  it.each(Object.entries(cases))("%s: inside the free part of the screen, on the side with room", (_name, { area, at, up }) => {
    const placed = placeMenu(at, area);
    const c = card(placed.bounds);
    expect(placed.up).toBe(up);
    expect(c.right - c.left).toBe(CARD_WIDTH);
    expect(c.left).toBeGreaterThanOrEqual(area.x);
    expect(c.right).toBeLessThanOrEqual(area.x + area.width);
    expect(c.top).toBeGreaterThanOrEqual(area.y);
    expect(c.bottom).toBeLessThanOrEqual(area.y + area.height);
    expect(c.bottom - c.top).toBeGreaterThan(300);
  });
});

it("the arrows go round, and start from the end they come from", () => {
  expect([step(-1, 1, 4), step(-1, -1, 4), step(3, 1, 4), step(0, -1, 4), step(1, 1, 4), step(-1, 1, 0)]).toEqual([0, 3, 0, 3, 2, -1]);
});
