// Purpose: boundary — the sound of the whole PC goes to the console's own page, on the person's press, and only where the system can give it.
import { describe, expect, it, vi } from "vitest";
import { canHearPc, hearsPc, seesWindow } from "../src/core/pcSound";
import { offerPcSound } from "../src/main/pcSound";

vi.mock("electron", () => ({ BrowserWindow: {}, desktopCapturer: {}, Menu: {} }));

describe("the sound of the PC", () => {
  it("is offered on Windows and from macOS 14.2 (Darwin 23.2) on", () => {
    expect(canHearPc("win32", "10.0.19045")).toBe(true);
    expect(canHearPc("darwin", "23.2.0")).toBe(true);
    expect(canHearPc("darwin", "24.0.0")).toBe(true);
    expect(canHearPc("darwin", "23.1.0")).toBe(false);
    expect(canHearPc("darwin", "22.6.0")).toBe(false);
    expect(canHearPc("linux", "6.8.0")).toBe(false);
  });

  it("goes to nobody else, and to nobody without a press", () => {
    const asked = { audioRequested: true, userGesture: true };
    expect(hearsPc(asked, true)).toBe(true);
    expect(hearsPc(asked, false)).toBe(false);
    expect(hearsPc({ ...asked, userGesture: false }, true)).toBe(false);
    expect(hearsPc({ ...asked, audioRequested: false }, true)).toBe(false);
  });

  it("is apart from the picture of a window, which is asked for alone and on a press too", () => {
    const asked = { audioRequested: false, videoRequested: true, userGesture: true };
    expect(seesWindow(asked, true)).toBe(true);
    expect(seesWindow(asked, false)).toBe(false);
    expect(seesWindow({ ...asked, userGesture: false }, true)).toBe(false);
    expect(seesWindow({ ...asked, audioRequested: true }, true)).toBe(false);
  });

  it("is denied with null, and given with the page's own picture", () => {
    let handler!: (request: object, callback: (streams: unknown) => void) => void;
    offerPcSound({ setDisplayMediaRequestHandler: (h: typeof handler) => { handler = h; } } as never, "https://quring.example");
    const top: { top?: object } = {};
    top.top = top;
    const asked = { frame: top, securityOrigin: "https://quring.example/", audioRequested: true, userGesture: true };
    const answer = (request: object) => {
      const callback = vi.fn();
      handler(request, callback);
      return callback.mock.calls;
    };
    expect(answer(asked)).toEqual([[{ video: top, audio: "loopback" }]]);
    for (const denied of [{ frame: null }, { frame: { top } }, { securityOrigin: "https://other.example/" }, { userGesture: false }]) {
      expect(answer({ ...asked, ...denied })).toEqual([[null]]);
    }
  });
});
