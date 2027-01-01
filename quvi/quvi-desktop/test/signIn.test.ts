import { beforeEach, describe, expect, it, vi } from "vitest";
import type { QuringApi } from "../src/main/api";
import type { LocalWindowOptions } from "../src/main/localWindow";

// invariant — the browser opens for a sign-in only when the person presses a button of the app's sign-in screen, never because the window
// reached the sign-in page; and whatever the press was, the app takes back only a sign-in made for its own state and secret.
// Rule: SHL-C7

const opened = vi.hoisted(() => ({ urls: [] as string[], screens: [] as { input: unknown; opts: unknown }[] }));
vi.mock("electron", () => ({ shell: { openExternal: async (u: string) => void opened.urls.push(u) } }));
vi.mock("../src/main/config", () => ({ SERVER_ORIGIN: "https://console.test" }));
vi.mock("../src/main/branding", () => ({ readLogos: async () => ({ light: null, dark: null }) }));
vi.mock("../src/main/message", () => ({ showMessage: async () => undefined }));
vi.mock("../src/main/localWindow", () => ({
  openLocal: (_page: string, input: unknown, opts: unknown) => {
    opened.screens.push({ input, opts });
    let up = true;
    return { result: new Promise(() => undefined), isOpen: () => up, close: () => void (up = false), focus: () => undefined, onClosed: () => undefined };
  },
}));
import { challengeOf, loginUrl } from "../src/core/handoff";
import { parseSignInOptions, signInWays } from "../src/core/signIn";
import { Login } from "../src/main/login";

const screen = () => opened.screens.at(-1)!.opts as LocalWindowOptions;
const redeemed: { code: string; verifier: string }[] = [];
let signedIn: number;
let now: number;

function login(options: () => Promise<Response> = async () => new Response("{}")): Login {
  const api = {
    fetch: options,
    postJson: async (_path: string, body: { code: string; verifier: string }) => (redeemed.push(body), { ok: true }),
    sessionCookie: async () => "cookie",
  };
  return new Login(api as unknown as QuringApi, () => void signedIn++, () => undefined);
}

beforeEach(() => {
  opened.urls.length = opened.screens.length = redeemed.length = signedIn = 0;
  now = 10_000;
  vi.spyOn(performance, "now").mockImplementation(() => now);
  return () => void vi.restoreAllMocks();
});

describe("the sign-in screen", () => {
  it("★ opens no browser by itself, however often the window reaches the sign-in page", () => {
    const l = login();
    l.start();
    l.start();
    l.start(true);
    expect(opened.screens.map((s) => s.input)).toEqual([{ server: "https://console.test", signedOut: false }]);
    expect(opened.urls).toEqual([]);
  });

  it("opens it on a press, once for a double click, and again for a later one", () => {
    login().start();
    screen().onAction!("idp");
    now += 200;
    screen().onAction!("idp");
    expect(opened.urls).toHaveLength(1);
    now += 5_000;
    screen().onAction!("browser");
    expect(opened.urls).toHaveLength(2);
    now += 5_000;
    screen().onAction!("anything else");
    expect(opened.urls).toHaveLength(2);
  });

  it.each(["idp", "browser", "signup"])("signs in with what comes back from a press of %s, checked by its state and secret", async (way) => {
    const l = login();
    l.start();
    screen().onAction!(way);
    const to = new URL(opened.urls[0]!);
    const q = way === "signup" ? new URL(to.searchParams.get("returnTo")!, to.origin).searchParams : to.searchParams;
    await l.handleUrl(`quring://auth?code=other&state=${"x".repeat(43)}`);
    expect([redeemed, signedIn]).toEqual([[], 0]);
    await l.handleUrl(`quring://auth?code=c1&state=${q.get("state")}`);
    expect(redeemed.map((r) => [r.code, challengeOf(r.verifier)])).toEqual([["c1", q.get("challenge")]]);
    expect(signedIn).toBe(1);
  });

  it("still has a button when the server does not say how its people sign in", async () => {
    for (const answer of [async () => { throw new Error("offline"); }, async () => new Response("no", { status: 503 }), async () => new Response("<html>")]) {
      login(answer).start();
      const o = await screen().onRequest!("options", null);
      expect(o).toBeNull();
      expect(signInWays(o as null)).toEqual(["browser"]);
    }
  });
});

describe("its buttons", () => {
  const ways = (raw: object) => signInWays(parseSignInOptions(raw));

  it("follow the deployment: its provider first, the browser's own page wherever a password is taken", () => {
    expect(ways({ passwordLogin: false, signup: false, idpName: "Acme SSO" })).toEqual(["idp"]);
    expect(ways({ passwordLogin: true, signup: true, idpName: "Acme SSO" })).toEqual(["idp", "browser", "signup"]);
    expect(ways({ passwordLogin: true, signup: false })).toEqual(["browser"]);
    expect(ways({ passwordLogin: false, signup: false, idpName: null })).toEqual(["browser"]);
  });

  it("lead to the app's own address, with the way beside it", () => {
    const a = { state: "s-123", challenge: "c_456" };
    const plain = "/native/login?client=desktop&state=s-123&challenge=c_456";
    expect(loginUrl("https://console.test", a, "browser")).toBe(`https://console.test${plain}`);
    expect(loginUrl("https://console.test", a, "idp")).toBe(`https://console.test${plain}&via=idp`);
    const signup = new URL(loginUrl("https://console.test", a, "signup"));
    expect([signup.pathname, signup.searchParams.get("returnTo")]).toEqual(["/signup", plain]);
  });
});
