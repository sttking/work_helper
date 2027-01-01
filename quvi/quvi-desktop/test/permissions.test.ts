import { describe, expect, it } from "vitest";
import { serverMayHave } from "../src/core/permissions";

describe("server page permissions", () => {
  it("keeps the console's own permissions", () => {
    for (const p of ["clipboard-sanitized-write", "clipboard-read", "fullscreen", "notifications", "speaker-selection"]) {
      expect(serverMayHave(p)).toBe(true);
    }
    expect(serverMayHave("geolocation")).toBe(false);
    expect(serverMayHave("openExternal")).toBe(false);
  });

  it("lets the microphone through, and nothing else under media", () => {
    expect(serverMayHave("media", ["audio"])).toBe(true);
    expect(serverMayHave("media", ["video"])).toBe(false);
    expect(serverMayHave("media", ["audio", "video"])).toBe(false);
    expect(serverMayHave("media", ["unknown"])).toBe(false);
    expect(serverMayHave("media", ["audio", "unknown"])).toBe(false);
    expect(serverMayHave("media", [])).toBe(false);
    expect(serverMayHave("media")).toBe(false);
  });

  it("lets a request to capture come to where only the sound of the PC, or one window the person picks, is given", () => {
    expect(serverMayHave("display-capture")).toBe(true);
  });
});
