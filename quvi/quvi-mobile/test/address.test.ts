// Purpose: invariant — the app opens one https origin, and plain http only on the phone itself.
import { expect, test } from "vitest";
import { serverOrigin } from "../src/core/address";
import { versionCode } from "../src/core/version";

test.each([
  ["quring.example", "https://quring.example"],
  [" https://Quring.example/session/1?a=b ", "https://quring.example"],
  ["https://quring.example:8443", "https://quring.example:8443"],
  ["http://localhost:8080", "http://localhost:8080"],
  ["http://quring.example", null],
  ["http://localhost.example", null],
  ["https://user:pw@quring.example", null],
  ["javascript://quring.example/%0aalert(1)", null],
  ["file:///etc/hosts", null],
  ["quring example", null],
  ["", null],
])("%s → %s", (typed, origin) => expect(serverOrigin(typed)).toBe(origin));

test("a later version always has a higher code, and none is one Android refuses", () => {
  const codes = ["0.0.0", "0.0.2", "0.1.0", "0.1.999", "0.2.0", "1.0.0", "999.999.999"].map(versionCode);
  expect([...codes].sort((a, b) => a - b)).toEqual(codes);
  expect(codes[0]).toBeGreaterThan(0);
  expect(codes.at(-1)).toBeLessThan(2_100_000_000);
  expect(() => versionCode("1.2")).toThrow();
  expect(() => versionCode("1.1000.0")).toThrow();
});
