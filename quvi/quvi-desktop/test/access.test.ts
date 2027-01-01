import { beforeEach, expect, it, vi } from "vitest";
import { SecretSlots } from "../src/core/secrets";

// invariant — what the app keeps for a person's conversations is gone once that person is signed out, before anybody else's
// sign-in starts the link again; a server that does not answer ends nothing.
// Rule: RD-I20

vi.mock("../src/main/config", () => ({ SERVER_ORIGIN: "https://console.test" }));
const { closesKept, ServerLink } = await import("../src/main/relay/link");
const { Access } = await import("../src/main/access");

let answer: () => Promise<boolean | null>;
let secrets: SecretSlots;
let sizeAtStart: number[];
let access: InstanceType<typeof Access>;

beforeEach(async () => {
  secrets = new SecretSlots();
  sizeAtStart = [];
  const link = new ServerLink({ sessionCookie: () => new Promise(() => {}) } as never, "pc1", "0.0.1");
  link.onDown((why) => closesKept(why) && secrets.clear());
  const start = link.start.bind(link);
  link.start = () => {
    sizeAtStart.push(secrets.size);
    start();
  };
  access = new Access({ api: { signedIn: () => answer() }, link, reread: async () => {}, changed: () => {} });
  answer = async () => true;
  await access.refresh();
  secrets.put("s1", "TOKEN", "first person's");
});

it("empties the slots at once when the sign-in ends", () => {
  access.ended();
  expect([access.signedIn, secrets.size]).toEqual([false, 0]);
});

it("starts the next sign-in's link with no slot of the one before", async () => {
  access.ended();
  await access.refresh();
  expect(access.signedIn).toBe(true);
  expect(sizeAtStart).toEqual([0, 0]);
});

it("empties them when the server says the sign-in is over, and not when it gives no answer", async () => {
  answer = async () => null;
  await access.refresh();
  expect([access.signedIn, secrets.size]).toEqual([true, 1]);
  answer = async () => false;
  await access.refresh();
  expect([access.signedIn, secrets.size]).toEqual([false, 0]);
});

it("does not link again on an answer asked for before the sign-out", async () => {
  let say = (_: boolean) => {};
  answer = () => new Promise((r) => (say = r));
  const asked = access.refresh();
  access.ended();
  say(true);
  await asked;
  expect(access.signedIn).toBe(false);
  expect(sizeAtStart).toEqual([0]);
});
