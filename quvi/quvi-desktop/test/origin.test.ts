import { describe, expect, it } from "vitest";
import { httpOrigin, isLoginPage, isMcpConsentStart, isSameOrigin, resolveSameOrigin } from "../src/core/origin";

const S = "https://quring.example";

describe("origin rules", () => {
  it("knows the server's own pages", () => {
    expect(isSameOrigin("https://quring.example/home", S)).toBe(true);
    expect(isSameOrigin("https://quring.example.evil.example/home", S)).toBe(false);
    expect(isSameOrigin("http://quring.example/home", S)).toBe(false);
    expect(isSameOrigin("https://pr-5.quring.example/", S)).toBe(false);
    expect(httpOrigin("javascript:alert(1)")).toBeNull();
    expect(httpOrigin("file:///etc/passwd")).toBeNull();
  });

  it("resolves a notification url only onto the server", () => {
    expect(resolveSameOrigin("/webchat", S)).toBe("https://quring.example/webchat");
    expect(resolveSameOrigin("https://quring.example/a?b=1#c", S)).toBe("https://quring.example/a?b=1#c");
    expect(resolveSameOrigin("https://evil.example/", S)).toBeNull();
    expect(resolveSameOrigin("//evil.example/x", S)).toBeNull();
    expect(resolveSameOrigin("javascript:alert(1)", S)).toBeNull();
  });

  it("spots the login page and nothing else", () => {
    expect(isLoginPage("https://quring.example/login?returnTo=%2Fhome", S)).toBe(true);
    expect(isLoginPage("https://quring.example/login/oauth2/code/google", S)).toBe(false);
    expect(isLoginPage("https://quring.example/home", S)).toBe(false);
    expect(isLoginPage("https://evil.example/login", S)).toBe(false);
  });

  // incident 2026-12-22: a consent link clicked in the app set its cookie in the app's session, the authorization server's
  // page went to the system browser, and the callback came back there without the cookie and was refused.
  it("sends an MCP server's consent to the system browser from its start, and only that", () => {
    expect(isMcpConsentStart("https://quring.example/api/mcp-oauth/authorize?ticket=t", S)).toBe(true);
    expect(isMcpConsentStart("https://quring.example/api/mcp-oauth/callback?code=c&state=s", S)).toBe(false);
    expect(isMcpConsentStart("https://quring.example/api/mcp-servers", S)).toBe(false);
    expect(isMcpConsentStart("https://evil.example/api/mcp-oauth/authorize?ticket=t", S)).toBe(false);
  });
});
