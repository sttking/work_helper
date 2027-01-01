import { describe, expect, test } from "vitest";
import { cookieHeader, SESSION_COOKIE, SESSION_COOKIE_PATH } from "../src/core/session";

// invariant — the sign-in cookie is the server's own, set for `/api` only: the shell reads it from there and puts it by hand
// on every call outside that path (a wrong name or path leaves the update feed and the relay socket signed out, with no error to show).
describe("the sign-in session", () => {
  test("is the server's sign-in cookie, read where the server sets it", () => {
    expect(SESSION_COOKIE).toBe("quvi_login");
    expect(SESSION_COOKIE_PATH).toBe("/api/");
  });

  test("rides a call outside /api as one Cookie header", () => {
    expect(cookieHeader("qls.abc.def")).toBe("quvi_login=qls.abc.def");
  });
});
