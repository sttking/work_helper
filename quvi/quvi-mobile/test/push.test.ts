// Purpose: invariant — a pressed notification opens a conversation and nothing else, whoever made the link.
import { expect, test } from "vitest";
import { readOpened } from "../src/core/push";

test("a pressed notification names its conversation", () => {
  expect(readOpened("quring://open?path=%2Fsession%2Fc-1a2b&n=17")).toEqual({ path: "/session/c-1a2b", n: "17" });
  expect(readOpened("quring://open?path=%2Fmessages%2Fr-9&n=18")).toEqual({ path: "/messages/r-9", n: "18" });
});

test("a link that leads anywhere else is not followed", () => {
  for (const path of ["/settings", "//evil.test/session/1", "https://evil.test", "/session/../settings", "/session/1?x=1", "/session/", ""]) {
    expect(readOpened(`quring://open?path=${encodeURIComponent(path)}&n=1`)).toBeNull();
  }
  expect(readOpened("quring://open?path=%2Fsession%2F1")).toBeNull();
  expect(readOpened("quring://auth?code=c&state=s")).toBeNull();
});
