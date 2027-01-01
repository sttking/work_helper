import { describe, expect, it } from "vitest";
import {
  expectedName,
  expectedUrl,
  forgotten,
  formatSeconds,
  KEPT_ENDED,
  leavesByItself,
  leavingRuns,
  notifyWanted,
  pillSummary,
  RateMeter,
  retryable,
  secondsLeft,
  statusLine,
  withoutFinished,
} from "../src/core/downloads";
import type { DownloadRow, DownloadState } from "../src/shared/downloads";

const row = (state: DownloadState, o: Partial<DownloadRow> = {}): DownloadRow => ({
  id: 1,
  name: "a.pdf",
  state,
  received: 0,
  total: 0,
  rate: 0,
  missing: false,
  retryable: true,
  reason: "",
  leaving: false,
  ...o,
});

// Rule: SHL-C22
describe("the download panel", () => {
  it("what ended well leaves by itself; what is under way and what failed stays", () => {
    const all: DownloadState[] = ["preparing", "running", "paused", "done", "failed", "cancelled"];
    expect(all.filter(leavesByItself)).toEqual(["done", "cancelled"]);
  });

  it("nothing leaves under the pointer, out of the list the person opened, or while they are at another window", () => {
    const at = { hovered: false, listing: false, focused: true };
    expect(leavingRuns(at)).toBe(true);
    expect(leavingRuns({ ...at, hovered: true })).toBe(false);
    expect(leavingRuns({ ...at, listing: true })).toBe(false);
    expect(leavingRuns({ ...at, focused: false })).toBe(false);
  });

  it("the list nobody clears keeps the newest ended ones, and every failure and running one", () => {
    const rows = [row("running", { id: 0 }), ...Array.from({ length: KEPT_ENDED + 2 }, (_, i) => row("done", { id: i + 1 })), row("failed", { id: 99 })];
    expect(forgotten(rows).map((r) => r.id)).toEqual([KEPT_ENDED + 1, KEPT_ENDED + 2]);
    expect(forgotten([row("done")])).toEqual([]);
  });

  it("끝난 항목 지우기 keeps only what is under way", () => {
    const rows = [row("done", { id: 1 }), row("running", { id: 2 }), row("failed", { id: 3 }), row("preparing", { id: 4 }), row("paused", { id: 5 })];
    expect(withoutFinished(rows).map((r) => r.id)).toEqual([2, 4, 5]);
  });

  it("notifies only when the person is not looking at the window", () => {
    expect(notifyWanted({ visible: true, minimized: false, focused: true })).toBe(false);
    expect(notifyWanted({ visible: true, minimized: false, focused: false })).toBe(true);
    expect(notifyWanted({ visible: true, minimized: true, focused: false })).toBe(true);
    expect(notifyWanted({ visible: false, minimized: false, focused: false })).toBe(true);
  });

  it("the pill adds up the running downloads, and spins while one has no size or is preparing", () => {
    expect(pillSummary([row("running", { received: 25, total: 100 }), row("running", { received: 25, total: 100 })])).toEqual({
      kind: "live",
      fraction: 0.25,
      live: 2,
      failed: 0,
    });
    expect(pillSummary([row("running", { received: 25, total: 100 }), row("preparing")]).fraction).toBeNull();
    expect(pillSummary([row("running", { received: 25, total: 0 })]).fraction).toBeNull();
    expect(pillSummary([row("done"), row("failed")])).toMatchObject({ kind: "failed", failed: 1 });
    expect(pillSummary([row("done"), row("cancelled")])).toMatchObject({ kind: "done" });
  });

  it("says how far, how fast and how long is left", () => {
    expect(secondsLeft({ received: 0, total: 100, rate: 10 })).toBe(10);
    expect(secondsLeft({ received: 0, total: 0, rate: 10 })).toBeNull();
    expect(secondsLeft({ received: 0, total: 100, rate: 0 })).toBeNull();
    expect(formatSeconds(0.2)).toBe("1초");
    expect(formatSeconds(75)).toBe("1분 15초");
    expect(formatSeconds(3700)).toBe("1시간 1분");
    expect(statusLine(row("running", { received: 1048576, total: 10485760, rate: 1048576 }))).toBe("1.0 MB / 10.0 MB · 1.0 MB/s · 9초 남음");
    expect(statusLine(row("running", { received: 1048576 }))).toBe("1.0 MB");
    expect(statusLine(row("preparing"))).toBe("서버에서 파일을 준비하고 있어요…");
    expect(statusLine(row("paused", { received: 1048576 }))).toBe("일시정지됨 · 1.0 MB");
    expect(statusLine(row("paused", { received: 1048576, reason: "연결이 끊겼어요" }))).toBe("연결이 끊겼어요 · 1.0 MB");
    expect(statusLine(row("done", { total: 2048 }))).toBe("2.0 KB · 다운로드 폴더");
    expect(statusLine(row("done", { missing: true }))).toBe("옮겨졌거나 지워졌어요");
    expect(statusLine(row("failed", { reason: "연결이 끊겼어요" }))).toBe("연결이 끊겼어요");
  });

  it("measures speed over the last seconds and starts over after a pause", () => {
    const m = new RateMeter(3000);
    expect(m.rate()).toBe(0);
    m.add(0, 0);
    m.add(1000, 1000);
    expect(m.rate()).toBe(1000);
    m.add(5000, 9000);
    m.add(6000, 10000);
    // Only the last three seconds count: (10000 - 9000) / 1 s.
    expect(m.rate()).toBe(1000);
    m.reset();
    expect(m.rate()).toBe(0);
  });
});

describe("what the console may say about a download it starts", () => {
  const origin = "https://quring.example";
  it("takes an address on the server only", () => {
    expect(expectedUrl("https://quring.example/webchat/files/x.pdf", origin)).toBe("https://quring.example/webchat/files/x.pdf");
    expect(expectedUrl("blob:https://quring.example/8f2c", origin)).toBe("blob:https://quring.example/8f2c");
    expect(expectedUrl("https://evil.example/x.pdf", origin)).toBeNull();
    expect(expectedUrl("blob:https://evil.example/8f2c", origin)).toBeNull();
    expect(expectedUrl("file:///etc/passwd", origin)).toBeNull();
    expect(expectedUrl("javascript:alert(1)", origin)).toBeNull();
    expect(expectedUrl(42, origin)).toBeNull();
    expect(expectedUrl(origin + "/" + "a".repeat(5000), origin)).toBeNull();
  });
  it("takes a name as one line of text", () => {
    expect(expectedName("11월\n매출.xlsx")).toBe("11월 매출.xlsx");
    expect(expectedName("   ")).toBeNull();
    expect(expectedName(null)).toBeNull();
    expect(expectedName("a".repeat(400))?.length).toBe(255);
  });
  it("asks again only for an address, not for a page's in-memory file", () => {
    expect(retryable("https://quring.example/x")).toBe(true);
    expect(retryable("blob:https://quring.example/8f2c")).toBe(false);
  });
});
