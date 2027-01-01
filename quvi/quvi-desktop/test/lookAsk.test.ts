// boundary — a marked file is read only on the person's answer, which holds for that file as it is in that conversation; a window
// closed leaves everything out, and files that could not be read are one question for each granted folder.
//
// Rule: PCF-I6, PCF-A5
import { describe, expect, it, vi } from "vitest";
import type { Found } from "../src/core/pcLook";
import { type AskOptions, askAbout, LookAnswers, type LookedFile } from "../src/main/pcFiles/lookAsk";
import type { PcLookInput, PcLookOutput } from "../src/shared/local";

const RESIDENT: Found = { outcome: "ask", marks: [{ row: 5, kind: "resident", count: 3 }] };
const SCAN: Found = { outcome: "unreadable", marks: [] };
const CLEAN: Found = { outcome: "clean", marks: [] };

const file = (key: string, found: Found, folder = "g-1", sha256 = `sha-${key}`): LookedFile => ({
  key,
  path: `C:\\업무\\${folder}\\${key}`,
  sha256,
  folder: { id: folder, path: `C:\\업무\\${folder}` },
  found,
});

function person(...says: (PcLookOutput | null | "never")[]) {
  const asked: PcLookInput[] = [];
  const answers = new LookAnswers();
  const options = (conversation = "1", more: Partial<AskOptions> = {}): AskOptions => ({
    conversation: { id: conversation, title: "정산" },
    server: "quring.example",
    model: "m",
    answers,
    unreadable: "ask",
    expiresAt: Date.now() + 60_000,
    open: (input) => {
      asked.push(input);
      const say = says.shift();
      let close = (): void => {};
      const result = say === "never" ? new Promise<null>((done) => (close = () => done(null))) : Promise.resolve(say ?? null);
      return { result, isOpen: () => true, close: () => close(), focus: () => {}, onClosed: () => {} };
    },
    ...more,
  });
  return { asked, answers, options };
}

describe("files asked for before they are read", () => {
  it("are asked in one window, with what marked each and never what was found", async () => {
    const p = person({ files: ["b.xlsx"], folders: [] });
    const files = [file("a.txt", CLEAN), file("b.xlsx", RESIDENT), file("c.xlsx", RESIDENT), file("d.png", SCAN), file("e.png", SCAN), file("f.png", SCAN, "g-2"), file("g.docx", { outcome: "locked", marks: [] })];
    expect(Object.fromEntries(await askAbout(files, p.options()))).toEqual({
      "a.txt": "read", "b.xlsx": "read", "c.xlsx": "left", "d.png": "left", "e.png": "left", "f.png": "left", "g.docx": "locked",
    });
    expect(p.asked).toHaveLength(1);
    expect(p.asked[0]!.marked.map((m) => [m.name, m.why])).toEqual([
      ["b.xlsx", ["주민등록번호로 보이는 번호가 3개 있어요"]],
      ["c.xlsx", ["주민등록번호로 보이는 번호가 3개 있어요"]],
    ]);
    expect(p.asked[0]!.unreadable.map((g) => [g.folder, g.names])).toEqual([["g-1", ["d.png", "e.png"]], ["g-2", ["f.png"]]]);
  });

  it("are left out when the window is closed, and are not asked again", async () => {
    const p = person(null);
    const files = [file("b.xlsx", RESIDENT), file("d.png", SCAN)];
    for (let i = 0; i < 2; i++) expect([...(await askAbout(files, p.options())).values()]).toEqual(["left", "left"]);
    expect(p.asked).toHaveLength(1);
  });

  it("are asked anew when the file changed, in another conversation, and after the answers are forgotten", async () => {
    const all = { files: ["b.xlsx"], folders: [] };
    const p = person(all, all, all, all);
    await askAbout([file("b.xlsx", RESIDENT)], p.options());
    await askAbout([file("b.xlsx", RESIDENT, "g-1", "other")], p.options());
    await askAbout([file("b.xlsx", RESIDENT)], p.options("2"));
    p.answers.forget("1");
    await askAbout([file("b.xlsx", RESIDENT)], p.options());
    expect(p.asked).toHaveLength(4);
  });

  it("one answer about unreadable files holds for that folder, and lets no marked file through", async () => {
    const p = person({ files: [], folders: ["g-1"] }, null);
    await askAbout([file("d.png", SCAN)], p.options());
    expect((await askAbout([file("e.png", SCAN)], p.options())).get("e.png")).toBe("read");
    expect(p.asked).toHaveLength(1);
    const later = await askAbout([file("b.xlsx", RESIDENT), file("f.png", SCAN, "g-2")], p.options());
    expect([...later.values()]).toEqual(["left", "left"]);
    expect(p.asked).toHaveLength(2);
  });

  it("unreadable ones run unasked where the deployment says so", async () => {
    const p = person();
    expect((await askAbout([file("d.png", SCAN)], p.options("1", { unreadable: "run" }))).get("d.png")).toBe("read");
    expect(p.asked).toHaveLength(0);
  });

  it("the same content under two names is left out when either is", async () => {
    const p = person({ files: ["a.xlsx"], folders: [] });
    const out = await askAbout([file("a.xlsx", RESIDENT, "g-1", "same"), file("b.xlsx", RESIDENT, "g-1", "same")], p.options());
    expect([...out.values()]).toEqual(["left", "left"]);
  });

  it("two calls at once ask one time", async () => {
    const p = person({ files: ["b.xlsx"], folders: [] });
    const both = await Promise.all([1, 2].map(() => askAbout([file("b.xlsx", RESIDENT)], p.options())));
    expect(both.map((m) => m.get("b.xlsx"))).toEqual(["read", "read"]);
    expect(p.asked).toHaveLength(1);
  });

  it("a window that ends with its call is no answer of the person's", async () => {
    vi.useFakeTimers();
    try {
      const p = person("never", { files: ["b.xlsx"], folders: [] });
      const first = askAbout([file("b.xlsx", RESIDENT)], p.options());
      await vi.advanceTimersByTimeAsync(60_001);
      expect((await first).get("b.xlsx")).toBe("left");
      expect((await askAbout([file("b.xlsx", RESIDENT)], p.options())).get("b.xlsx")).toBe("read");
    } finally {
      vi.useRealTimers();
    }
  });
});
