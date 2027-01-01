// @vitest-environment jsdom
import { beforeAll, beforeEach, expect, it, vi } from "vitest";

// incident 2026-12-30: held and let go, the logo in the voice's small window left the microphone open, since only a click was told.
// Rule: SHL-C24

const told: unknown[] = [];
let logo: HTMLButtonElement;
beforeAll(async () => {
  Object.assign(window, {
    matchMedia: () => ({ matches: false }),
    requestAnimationFrame: () => 0,
    quringVoice: { press: (what: unknown) => told.push(what), onState() {}, onLevel() {}, onStyle() {}, onLanguage() {} },
  });
  await import("../src/renderer/voice");
  logo = document.querySelector<HTMLButtonElement>(".small-window__logo")!;
});
beforeEach(() => {
  vi.useFakeTimers();
  told.length = 0;
  return () => void vi.useRealTimers();
});

const pointer = (type: string, button = 0) => logo.dispatchEvent(new MouseEvent(type, { bubbles: true, button }));
const click = (detail: number) => logo.dispatchEvent(new MouseEvent("click", { bubbles: true, detail }));

it("a short press is a tap, told once though a click follows it", () => {
  pointer("pointerdown");
  vi.advanceTimersByTime(100);
  pointer("pointerup");
  click(1);
  vi.advanceTimersByTime(1_000);
  expect(told).toEqual(["down", "mic"]);
});

it.each(["pointerup", "pointercancel"])("a long press is held until %s, and no tap", (end) => {
  pointer("pointerdown");
  vi.advanceTimersByTime(400);
  expect(told).toEqual(["down", "held"]);
  pointer(end);
  click(1);
  expect(told).toEqual(["down", "held", "up"]);
});

it("a short press that is cancelled does nothing", () => {
  pointer("pointerdown");
  pointer("pointercancel");
  vi.advanceTimersByTime(1_000);
  expect(told).toEqual(["down"]);
});

it("a press works after one whose end never came", () => {
  pointer("pointerdown");
  vi.advanceTimersByTime(400);
  told.length = 0;
  pointer("pointerdown");
  pointer("pointerup");
  expect(told).toEqual(["up", "down", "mic"]);
});

it("another button does nothing, and a press without a pointer is a tap", () => {
  pointer("pointerdown", 2);
  pointer("pointerup", 2);
  expect(told).toEqual([]);
  click(0);
  expect(told).toEqual(["mic"]);
});
