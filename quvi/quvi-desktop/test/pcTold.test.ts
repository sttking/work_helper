// boundary — what a person closes, opens or grants on the PC while the server is not reached is told to it later: once, in the
// order it was done, and only as the person who did it.
//
// Rule: PCF-C6
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, expect, it, vi } from "vitest";

vi.mock("electron", () => ({}));
vi.mock("../src/main/config", () => ({ SERVER_ORIGIN: "https://quring.example" }));
const { ApiError } = await import("../src/main/api");
const { PcTold } = await import("../src/main/pcFiles/pcTold");

let dir: string;
let cookie: string | null;
let fails: Error | null;
let heard: unknown[];
const post = vi.fn(async (_path: string, body: unknown): Promise<unknown> => {
  if (fails) throw fails;
  heard.push(body);
  return null;
});
const api = { sessionCookie: async () => cookie, postJson: async <T>(path: string, body: unknown) => (await post(path, body)) as T };
const start = () => new PcTold(join(dir, "pc-told.json"), api);
const settle = (): Promise<void> => new Promise((go) => setTimeout(go, 20));

beforeEach(() => {
  dir = mkdtempSync(join(tmpdir(), "pc-told-"));
  cookie = "kim's";
  fails = null;
  heard = [];
  post.mockClear();
  vi.spyOn(console, "warn").mockImplementation(() => undefined);
});
afterEach(() => {
  vi.restoreAllMocks();
  rmSync(dir, { recursive: true, force: true });
});

/** The app ran linked once, and runs again without the server. */
async function startedOffline() {
  start().account("kim");
  await settle();
  fails = new Error("offline");
  return start();
}

it("is told after the app started again and is linked, in the order it was done and once", async () => {
  const offline = await startedOffline();
  offline.tell("/a", 1);
  offline.tell("/a", 2);
  await settle();
  expect(heard).toEqual([]);
  fails = null;
  const again = start();
  again.account("kim");
  await settle();
  again.account("kim");
  await settle();
  expect(heard).toEqual([1, 2]);
});

it("waits for the person who did it when another one signs in", async () => {
  (await startedOffline()).tell("/a", 1);
  await settle();
  fails = null;
  cookie = "lee's";
  const app = start();
  app.account("lee");
  await settle();
  expect(heard).toEqual([]);
  cookie = "kim's next";
  app.account("kim");
  await settle();
  expect(heard).toEqual([1]);
});

it("is not kept for whoever signs in next when nobody was signed in", async () => {
  const app = await startedOffline();
  cookie = null;
  app.tell("/a", 1);
  await settle();
  fails = null;
  cookie = "lee's";
  app.account("lee");
  await settle();
  expect(heard).toEqual([]);
});

it.each([
  [400, [2]],
  [503, [1, 2]],
])("refused with %i, one the server will never take is let go and any other is sent again", async (status, told) => {
  const app = start();
  app.account("kim");
  await settle();
  post.mockRejectedValueOnce(new ApiError(status, "refused"));
  app.tell("/a", 1);
  await settle();
  app.tell("/a", 2);
  await settle();
  expect(heard).toEqual(told);
});
