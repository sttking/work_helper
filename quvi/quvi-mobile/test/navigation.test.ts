// Purpose: invariant — only the server's own pages open in the app, and a sign-in never does.
import { describe, expect, test } from "vitest";
import { destinationOf, safeReturn } from "../src/core/navigation";

const server = "https://quring.example";

test.each([
  [`${server}/`, "app"],
  [`${server}/session/1`, "app"],
  [`${server}/loginhelp`, "app"],
  ["about:blank", "app"],
  [`${server}/api/mcp-oauth/authorize?x=1`, "browser"],
  [`${server}/native`, "browser"],
  [`${server}/native/login`, "app"],
  ["https://quring.example.evil.test/", "browser"],
  ["https://quring.example@evil.test/", "browser"],
  ["http://quring.example/", "browser"],
  ["mailto:a@quring.example", "browser"],
  ["intent://x#Intent;scheme=https;end", "nowhere"],
  ["file:///data/data", "nowhere"],
  ["javascript:alert(1)", "nowhere"],
  ["quring://auth?code=a&state=b", "nowhere"],
  ["not an address", "nowhere"],
])("%s → %s", (url, to) => expect(destinationOf(url, server).to).toBe(to));

describe("the server's sign-in page", () => {
  test("is taken over, with the place to come back to", () => {
    expect(destinationOf(`${server}/login?returnTo=%2Fsession%2F1%3Fa%3Db`, server)).toEqual({ to: "signIn", returnTo: "/session/1?a=b", chosen: false });
  });
  test("tells a sign-out from a lost sign-in", () => {
    expect(destinationOf(`${server}/login?returnTo=%2F&logout=1`, server)).toEqual({ to: "signIn", returnTo: "/", chosen: true });
  });
});

test.each(["//evil.test", "/\\evil.test", "https://evil.test", "/login?returnTo=/login", "/a\\b", null])("%s is not a place to come back to", (raw) =>
  expect(safeReturn(raw)).toBe("/"));
