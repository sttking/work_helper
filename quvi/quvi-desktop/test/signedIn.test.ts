import type { Session } from "electron";
import { expect, test, vi } from "vitest";

// incident — 2026-12-23: a signed-in app never opened its link (the server saw no desktop app of the person) because it asked who is
// signed in at a door that takes an access token, and read its 401 to the cookie as "signed out". The app is signed in when the
// server takes its cookie, signed out only when the server says 401, and an error of the server's own is no answer.

vi.mock("../src/main/config", () => ({ SERVER_ORIGIN: "https://console.test" }));
const { QuringApi } = await import("../src/main/api");

const COOKIE = "qls.abc.def";

/** The server's doors as they are: `/native/command-rules` reads the sign-in cookie, `/api/me` an access token only. */
function server(opts: { cookie: string | null; down?: number | "unreachable" }) {
  const fetch = async (url: string, init: RequestInit) => {
    if (opts.down === "unreachable") throw new TypeError("net::ERR_CONNECTION_REFUSED");
    if (opts.down) return new Response("", { status: opts.down });
    const headers = new Headers(init.headers);
    const path = new URL(url).pathname;
    const ok =
      path === "/native/command-rules" ? headers.get("Cookie") === `quvi_login=${COOKIE}` : path === "/api/me" ? headers.has("Authorization") : false;
    return new Response(ok ? "{}" : '{"code":"auth.required"}', { status: ok ? 200 : 401 });
  };
  const cookies = { get: async () => (opts.cookie === null ? [] : [{ value: opts.cookie }]) };
  return new QuringApi({ fetch, cookies } as unknown as Session);
}

test("a person whose sign-in cookie the server takes is signed in", async () => {
  expect(await server({ cookie: COOKIE }).signedIn()).toBe(true);
});

test("no cookie, or one the server no longer takes, is signed out", async () => {
  expect(await server({ cookie: null }).signedIn()).toBe(false);
  expect(await server({ cookie: "qls.old.old" }).signedIn()).toBe(false);
});

test("a server that is restarting or unreachable has not said the person signed out", async () => {
  expect(await server({ cookie: COOKIE, down: 502 }).signedIn()).toBeNull();
  expect(await server({ cookie: COOKIE, down: "unreachable" }).signedIn()).toBeNull();
});

// incident — 2026-12-24: once the console kept a `Path=/` cookie, the server got that cookie instead of the sign-in header the
// app set by hand, so every call outside `/api` answered 401 and no remote command ran.
/** The network stack: a request that goes with the jar carries the jar's cookies for its path in place of the header set on it. */
function jarred() {
  const seen: { path: string; cookie: string | null; kept: boolean }[] = [];
  const fetch = async (url: string, init: RequestInit) => {
    const path = new URL(url).pathname;
    const withJar = init.credentials === "include";
    const cookie = withJar ? "quring_first_paint=ko.dark" : new Headers(init.headers).get("Cookie");
    seen.push({ path, cookie, kept: withJar });
    return new Response("{}", { status: 200 });
  };
  const cookies = { get: async () => [{ value: COOKIE }] };
  return { api: new QuringApi({ fetch, cookies } as unknown as Session), seen };
}

test("another cookie of the console's does not take the place of the sign-in outside /api", async () => {
  const { api, seen } = jarred();
  await api.getJson("/native/hosts");
  await api.getJson("/relay/pending");
  expect(seen.map((s) => s.cookie)).toEqual([`quvi_login=${COOKIE}`, `quvi_login=${COOKIE}`]);
});

test("the sign-in redemption goes with the jar, so the cookie it is answered with is kept", async () => {
  const { api, seen } = jarred();
  await api.postJson("/native/session", {});
  expect(seen[0]!.kept).toBe(true);
});
