import { describe, expect, it } from "vitest";
import { parseRect, parseStyle, scaleRect } from "../src/core/viewRect";

describe("the view's place in the main window", () => {
  it("takes the page's rectangle times its zoom, in whole pixels", () => {
    expect(scaleRect({ x: 188.4, y: 52, width: 1000.2, height: 700 }, 1.25, 0)).toEqual({ x: 236, y: 65, width: 1250, height: 875 });
    expect(scaleRect({ x: -5, y: 0, width: 10, height: 10 }, 1, 0)).toEqual({ x: 0, y: 0, width: 5, height: 10 });
  });

  it("refuses what is not a rectangle", () => {
    expect(parseRect({ x: 0, y: 0, width: 10, height: 10 })).toEqual({ x: 0, y: 0, width: 10, height: 10 });
    expect(parseRect({ x: 0, y: 0, width: 0, height: 10 })).toBeNull();
    expect(parseRect({ x: "0", y: 0, width: 10, height: 10 })).toBeNull();
    expect(parseRect({ x: 0, y: 0, width: 1e9, height: 10 })).toBeNull();
    expect(parseRect(null)).toBeNull();
  });
});

describe("the console's theme in the app's panels", () => {
  it("takes the scheme and the known colour tokens, and drops anything that is not a colour", () => {
    expect(
      parseStyle({
        scheme: "dark",
        tokens: { "--fill-surface": "#282a36", "--text-danger": "oklch(78% .16 25)", "--fill-ground": "url(https://x/y)", "--evil": "#000", "--text-primary": "#fff; color: red" },
      }),
    ).toEqual({ scheme: "dark", tokens: { "--fill-surface": "#282a36", "--text-danger": "oklch(78% .16 25)" } });
    expect(parseStyle({ scheme: "sepia", tokens: {} })).toBeNull();
    expect(parseStyle(null)).toBeNull();
  });
});
