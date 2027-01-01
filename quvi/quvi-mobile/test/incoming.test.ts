// Purpose: invariant — a page's file is written whole or not at all, under a name that stays in its folder.
import { expect, test } from "vitest";
import { Incoming, safeName } from "../src/core/incoming";

const piece = (seq: number, pieces = 3) => ({ id: "f1", name: "a.txt", mime: "", seq, pieces, data: "" });

function collecting(write: () => void = () => {}) {
  const log: string[] = [];
  return { log, incoming: new Incoming((_id, name) => ({ write: () => { log.push(`write ${name}`); write(); }, discard: () => log.push("discard") })) };
}

test("a piece out of order throws the file away", () => {
  const { log, incoming } = collecting();
  expect([incoming.take(piece(0)), incoming.take(piece(2)), incoming.take(piece(1))]).toEqual(["more", "failed", "failed"]);
  expect(log).toEqual(["write a.txt", "discard"]);
});

test("a full disk throws the file away", () => {
  const { log, incoming } = collecting(() => { throw new Error("no space"); });
  expect(incoming.take(piece(0))).toBe("failed");
  expect(log.at(-1)).toBe("discard");
});

test("a page that goes away takes its unfinished files with it", () => {
  const { log, incoming } = collecting();
  incoming.take(piece(0));
  incoming.dropAll();
  expect(log.at(-1)).toBe("discard");
});

test.each([
  ["../../etc/passwd", "passwd"],
  ["a\\b.txt", "b.txt"],
  [".hidden", "hidden"],
  ["보고서: 1?.xlsx", "보고서_ 1_.xlsx"],
  ["gpj\u202e.exe", "gpj_.exe"],
  ["..", "download"],
  ["", "download"],
])("%s is written as %s", (raw, name) => expect(safeName(raw)).toBe(name));

test("a long name keeps its ending", () => {
  const name = safeName("가".repeat(300) + ".xlsx");
  expect(name).toHaveLength(120);
  expect(name.endsWith(".xlsx")).toBe(true);
});
