import { describe, expect, it } from "vitest";
import { bridgeScope } from "../src/core/bridgeScope";

// A second console window (Ctrl+Shift+N, a conversation's [새 창으로 열기]) shares the main window's session and
// preload, so the sender check must tell them apart: only the main window's page may draw or ring through the app.

const S = "https://quring.example";
const page = { topFrame: true, url: "https://quring.example/webchat", sameSession: true, isMainWindow: true };

describe("which window a bridge call comes from", () => {
  it("is the main window's for its own page, and a secondary one's for any other console window", () => {
    expect(bridgeScope(page, S)).toBe("main");
    expect(bridgeScope({ ...page, isMainWindow: false }, S)).toBe("secondary");
  });

  it("gives no bridge to a subframe, another session or another origin, whichever window it is in", () => {
    for (const isMainWindow of [true, false]) {
      expect(bridgeScope({ ...page, isMainWindow, topFrame: false }, S)).toBeNull();
      expect(bridgeScope({ ...page, isMainWindow, sameSession: false }, S)).toBeNull();
      expect(bridgeScope({ ...page, isMainWindow, url: "https://evil.example/" }, S)).toBeNull();
      expect(bridgeScope({ ...page, isMainWindow, url: "https://quring.example.evil.example/" }, S)).toBeNull();
    }
  });
});
