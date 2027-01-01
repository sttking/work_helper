// boundary — a file that looks sensitive leaves the PC only on the person's yes, whatever could or could not be read of it.
//
// Rule: PCF-I6
import { expect, it, vi } from "vitest";
import { type About, NO_POLICY } from "../src/core/pcFileArgs";
import type { LookedText } from "../src/core/pcLook";
import { LookAnswers } from "../src/main/pcFiles/lookAsk";
import { lookThrough } from "../src/main/pcFiles/lookThrough";
import type { Ready } from "../src/main/pcFiles/pcFiles";
import type { PendingCall } from "../src/main/relay/callKinds";
import type { PcLookInput, PcLookOutput } from "../src/shared/local";

const about: About = { server: "s", model: "m", viewers: [] };
const c = { id: "1", conversation: { id: "c", title: "대화" }, expiresAt: new Date(Date.now() + 600_000).toISOString() } as PendingCall;
const file = (name: string, text: Partial<LookedText> | "changed", o: Partial<Ready> = {}): Ready =>
  ({
    name, path: `D:\\일\\${name}`, sha256: name, looksSecret: false, grant: { id: "g", place: { path: "D:\\일" } },
    words: async () => (text === "changed" ? { state: "changed" } : { state: "text", text: "", labels: [], partial: false, ...text }),
    ...o,
  }) as unknown as Ready;
const window = (answer: PcLookOutput | null) =>
  vi.fn((_input: PcLookInput) => ({ result: Promise.resolve(answer), isOpen: () => true, close: () => {}, focus: () => {}, onClosed: () => {} }));

it("asks once for all that is marked, and leaves out what got no yes", async () => {
  const files = [
    file("회의.txt", { text: "안건" }),
    file("명단.txt", { text: "900101-1234567" }),
    file("스캔.pdf", { state: "unreadable" }),
    file("잠김.xlsx", { state: "locked" }),
    file("도구.bin", { state: "unreadable" }, { looksSecret: true }),
  ];
  const open = window({ files: ["1"], folders: [] });
  const answers = new LookAnswers();
  expect(await lookThrough(c, files, about, NO_POLICY, answers, open)).toEqual(["read", "read", "left", "locked", "left"]);
  expect(open).toHaveBeenCalledTimes(1);
  expect(open.mock.calls[0]![0]).toMatchObject({ marked: [{ name: "명단.txt" }, { name: "도구.bin" }], unreadable: [{ names: ["스캔.pdf"] }] });
  // The answers hold in the conversation: the read that follows the check does not ask again.
  expect(await lookThrough(c, [files[1]!], about, NO_POLICY, answers, open)).toEqual(["read"]);
  expect(open).toHaveBeenCalledTimes(1);
});

it("does not judge a file by another's words", async () => {
  await expect(lookThrough(c, [file("a.txt", "changed")], about, NO_POLICY, new LookAnswers(), window(null))).rejects.toThrow(/바뀌었어요/);
});
