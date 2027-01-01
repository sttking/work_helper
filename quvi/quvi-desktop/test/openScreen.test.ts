import { describe, expect, it } from "vitest";
import { parseAuthUrl } from "../src/core/handoff";
import { parseOpenUrl, screenAfterSignIn } from "../src/core/openScreen";

// invariant — an address anybody can make opens a screen of this app's own server and does nothing else.
// Rule: SHL-C36

const HERE = "https://quring.example";
const address = (path: string, server = HERE) => `quring://open?${new URLSearchParams({ path, server })}`;
const open = (path: string, server?: string) => parseOpenUrl(address(path, server), HERE);

describe("parseOpenUrl", () => {
  it.each([
    "/", "/new", "/settings", "/servers", "/native", "/apps", "/apps/market", "/messages", "/messages/new", "/messages/r-9?at=m1",
    "/session/c-1a2b", "/app/sales?view=full#/orders/3?tab=a", "/audit-log?user=a", "/admin/inbox/answer", "/admin/inbox/12",
  ])("opens the screen %s", (path) => {
    expect(open(path)).toEqual({ kind: "open", path });
  });

  it("accepts the slash Windows may add after the host", () => {
    expect(parseOpenUrl(address("/new").replace("open?", "open/?"), HERE)).toEqual({ kind: "open", path: "/new" });
  });

  it.each([
    "", "session/1", "//evil.example/session/1", "/\\evil.example", "\\\\evil.example", "/\t/evil.example", "/session/1\n", "https://evil.example/session/1",
    "https://quring.example/session/1", "javascript:alert(1)", "file:///etc/passwd", "@evil.example", ".evil.example",
  ])("refuses %j, which is no path of the server", (path) => {
    expect(open(path)).toEqual({ kind: "refused" });
  });

  it.each([
    "/api/mcp-oauth/authorize?ticket=t", "/session/../api/sessions", "/session/%2e%2e/api/x", "/native/login?client=desktop", "/login?logout=1",
    "/signup?code=c", "/oauth/authorize", "/quvi-bot/secret-card?id=1", "/notification-response?t=x", "/session/1/share", "/settingsx",
  ])("refuses %s, which is no screen to look at", (path) => {
    expect(open(path)).toEqual({ kind: "refused" });
  });

  it("drops a sentence for the message box, and a fragment no App reads", () => {
    expect(open("/new?q=delete%20it&x=1#claudeAccounts")).toEqual({ kind: "open", path: "/new?x=1" });
  });

  it("says which server a screen of another one is on", () => {
    expect(open("/session/1", "https://other.example")).toEqual({ kind: "otherServer", server: "https://other.example" });
    expect(open("/session/1", "https://quring.example:8443")).toEqual({ kind: "otherServer", server: "https://quring.example:8443" });
  });

  it("refuses an address that does not say its server", () => {
    expect(parseOpenUrl("quring://open?path=%2Fnew", HERE)).toEqual({ kind: "refused" });
    expect(open("/new", "javascript:1")).toEqual({ kind: "refused" });
  });

  it("leaves every other address to its own reader, and none of its own to the sign-in", () => {
    for (const other of ["quring://auth?code=a&state=b", "quring://step-up?nonce=n", "quring://open.evil?path=/", "https://open?path=/", "x"]) {
      expect(parseOpenUrl(other, HERE)).toBeNull();
    }
    expect(parseAuthUrl(address("/new") + "&code=a&state=b")).toBeNull();
  });
});

describe("screenAfterSignIn", () => {
  const login = (returnTo: string, more = "") => `${HERE}/login?returnTo=${encodeURIComponent(returnTo)}${more}`;

  it("keeps the screen whose opening the sign-in stands in the way of", () => {
    expect(screenAfterSignIn(login("/session/1"), "/session/1")).toBe("/session/1");
    expect(screenAfterSignIn(login("/app/a"), "/app/a#/orders/3")).toBe("/app/a#/orders/3");
  });

  it("forgets it when the person signed out, or was elsewhere by then", () => {
    expect(screenAfterSignIn(login("/session/1", "&logout=1"), "/session/1")).toBeNull();
    expect(screenAfterSignIn(login("/session/2"), "/session/1")).toBeNull();
    expect(screenAfterSignIn(`${HERE}/login`, "/session/1")).toBeNull();
    expect(screenAfterSignIn(login("/session/1"), null)).toBeNull();
  });
});
