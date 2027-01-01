// Purpose: invariant — a sign-in is taken only if this app started it, for this server, once.
import { expect, test } from "vitest";
import { type Attempt, begun, finished, loginUrl, NO_ATTEMPTS, parseCallback, readAttempts, take } from "../src/core/handoff";

const server = "https://quring.example";
const a = (state: string, startedAt = 0): Attempt => ({ state, verifier: `v-${state}`, server, startedAt });

test("the browser's answer is read, and nothing else is", () => {
  expect(parseCallback("quring://auth?code=c%2B1&state=s")).toEqual({ code: "c+1", state: "s" });
  expect(parseCallback("quring://auth/?code=c&state=s")).toEqual({ code: "c", state: "s" });
  for (const other of ["quring://auth?code=c", "quring://other?code=c&state=s", "https://auth?code=c&state=s", "quring://auth.evil?code=c&state=s"]) {
    expect(parseCallback(other)).toBeNull();
  }
});

test("an answer is good once; the same link again is a repeat, not a stranger's", () => {
  const taken = take(begun(NO_ATTEMPTS, a("s1")), "s1", server, 1_000);
  if (taken.kind !== "ours") throw new Error(taken.kind);
  expect(taken.attempt.verifier).toBe("v-s1");
  expect(take(taken.left, "s1", server, 1_001).kind).toBe("repeat");
});

test("a sign-in this app did not start, one for another server and one too old are refused", () => {
  const open = begun(NO_ATTEMPTS, a("s1"));
  expect(take(open, "s2", server, 1).kind).toBe("foreign");
  expect(take(open, "s1", "https://other.example", 1).kind).toBe("foreign");
  expect(take(open, "s1", server, 15 * 60_000).kind).toBe("foreign");
});

test("once signed in, a second browser tab's late answer is a repeat", () => {
  const both = begun(begun(NO_ATTEMPTS, a("s1")), a("s2"));
  expect(take(finished(both), "s2", server, 1).kind).toBe("repeat");
});

test("what is kept on the phone comes back, and a damaged record is no attempt", () => {
  const kept = begun(NO_ATTEMPTS, a("s1"));
  expect(readAttempts(JSON.stringify(kept))).toEqual(kept);
  for (const bad of [null, "", "{", "[]", "{\"open\":[{\"state\":1}],\"retired\":[2]}"]) expect(readAttempts(bad)).toEqual(NO_ATTEMPTS);
});

test("the address is the one the server's page accepts from an installed app", () => {
  expect(loginUrl(server, "s-_1", "c")).toBe("https://quring.example/native/login?client=desktop&state=s-_1&challenge=c");
});
