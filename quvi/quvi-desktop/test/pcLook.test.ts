// invariant — a paper is asked for by each of the marks the rule names, by the form of a number and never by its value being told,
// and ordinary papers with long numbers or words of secrecy are not.
//
// Rule: PCF-I6, PCF-A5
import { describe, expect, it } from "vitest";
import { judge, type LookedText, LOOK_POLICY, type LookPolicy, nameMarked } from "../src/core/pcLook";

const NOW = Date.UTC(2026, 11, 28);
const told = (text: string, more: Partial<LookedText> = {}): LookedText => ({ state: "text", text, labels: [], partial: false, ...more });
const marks = (text: string, policy: Partial<LookPolicy> = {}, name = "정리본.docx") => judge({ name, text: told(text), policy: { ...LOOK_POLICY, ...policy }, now: NOW }).marks.map((m) => [m.row, m.kind, m.count]);
const many = (n: number, f: (i: number) => string): string => Array.from({ length: n }, (_, i) => f(i)).join("\n");

describe("what marks a file", () => {
  it("a lock comes before all, and what could not be read is told only when nothing else marks it", () => {
    const of = (name: string, text: LookedText) => judge({ name, text, now: NOW }).outcome;
    expect(of("급여.xlsx", told("", { state: "locked" }))).toBe("locked");
    expect(of("a.png", told("", { state: "unreadable", partial: true }))).toBe("unreadable");
    expect(of("a.pdf", told("첫 쪽만 글이다", { partial: true }))).toBe("unreadable");
    expect(of("통장사본.png", told("", { state: "unreadable" }))).toBe("ask");
    expect(of("a.txt", told(""))).toBe("clean");
  });

  it.each(["급여대장_11월.xlsx", "인사 평가 결과.docx", "진단서_김하나.pdf", "2026 salary table.xlsx", "Payroll_11.csv", "비밀번호.txt", "server.pem", "여권 사본.jpg"])("the name %s", (n) => {
    expect(nameMarked(n)).toBe(true);
  });

  it.each(["인사말.docx", "제품 평가.xlsx", "서비스 진단.pptx", "소장님 말씀.txt", "secretary guide.docx", "11월 매출.xlsx"])("not the name %s", (n) => {
    expect(nameMarked(n)).toBe(false);
  });

  it("a key in its words", () => {
    expect(marks("-----BEGIN RSA PRIVATE KEY-----")).toEqual([[3, "key", 1]]);
  });

  it("a label that says confidential, or only those the deployment names", () => {
    const by = (name: string | null, labels: string[] = []) => judge({ name: "a.docx", text: told("", { labels: [{ id: "ID-1", name }] }), policy: { ...LOOK_POLICY, labels }, now: NOW }).marks.length;
    expect([by("Highly Confidential"), by("대외비"), by("Non-confidential"), by("일반"), by(null)]).toEqual([1, 1, 0, 0, 0]);
    expect([by("사외 공유 금지", ["사외 공유 금지"]), by(null, ["id-1"]), by("대외비", ["사외 공유 금지"])]).toEqual([1, 1, 0]);
  });

  it.each(["대외비", "[대외비] 11월 보고", "- Company Confidential -", "대 외 비", "보안등급: 기밀", "보안등급 \t : \t 사내 기밀", "보안등급-1급", "문서 등급\t대외비\t", "페이지 1 | 사내 대외비"])("the mark %s", (t) => {
    expect(marks(`제목\n${t}\n본문입니다.`)).toEqual([[4, "confidential", 1]]);
  });

  it.each([
    "제7조(비밀유지) 상대방의 기밀 정보를 제3자에게 알리지 아니한다.",
    "대외비 문서는 잠금장치가 있는 곳에 보관한다.",
    "This email may contain confidential information intended only for the recipient.",
    "보안등급: 일반",
    "□ 대외비  ■ 일반",
  ])("not the sentence %s", (t) => {
    expect(marks(t)).toEqual([]);
  });
});

describe("a resident registration number", () => {
  it.each(["900101-1234567", "900101 - 1234567", "900101–1234567", "９００１０１-１２３４５６７", "9001011234567", "051231-4234567", "이름(900101-5234567)"])("%s", (t) => {
    expect(marks(t)).toEqual([[5, "resident", 1]]);
  });

  it.each([
    ["no such day", "900231-1234567"],
    ["a day to come", "270101-3234567"],
    ["a seventh digit of none", "900101-9234567"],
    ["part of a longer number", "PO-900101-1234567-1"],
    ["a company's number", "법인등록번호 110111-3234567"],
    ["a company's number with no word", "110111-1234567"],
    ["a bar code", "8801043012348"],
    ["one with its end covered", "900101-1******"],
  ])("not %s", (_why, t) => {
    expect(marks(t)).toEqual([]);
  });

  it("in two cells only under a word for one", () => {
    expect(marks("이름\t주민번호 앞\t뒤\n김하나\t900101\t1234567")).toEqual([[5, "resident", 1]]);
    expect(marks("이름\t수량\t금액\n나사\t900101\t1234567")).toEqual([]);
  });

  it("not a long row of numbers of which a few could be one", () => {
    expect(marks(many(30, (i) => (i % 10 === 0 ? `90010112345${10 + i}` : `77${10 + i}991234567`)))).toEqual([]);
  });

  it("is counted once however often it stands", () => {
    expect(marks("900101-1234567\n9001011234567\n900102-1234567")).toEqual([[5, "resident", 2]]);
  });
});

describe("card and account numbers", () => {
  const card = (i: number): string => {
    const body = `4000 1234 5678 ${100 + i}`.replaceAll(" ", "");
    const sum = [...body].reverse().reduce((n, c, k) => n + ((d) => (d > 9 ? d - 9 : d))(Number(c) * (k % 2 ? 1 : 2)), 0);
    return (body + ((10 - (sum % 10)) % 10)).replace(/(.{4})(?=.)/g, "$1-");
  };

  it("mark a file from five on", () => {
    expect(marks(many(5, card))).toEqual([[5, "card", 5]]);
    expect(marks(many(4, card))).toEqual([]);
    const rows = (n: number, head: string): string => `이름\t${head}\n${many(n, (i) => `김하나\t110-234-56789${i}`)}`;
    expect(marks(rows(5, "계좌번호"))).toEqual([[5, "account", 5]]);
    expect(marks(rows(4, "계좌번호"))).toEqual([]);
    expect(marks(rows(9, "부품 번호"))).toEqual([]);
  });

  it("count together against the five, each told by its own number", () => {
    const both = (c: number, a: number): string => `${many(c, card)}\n\n${many(a, (i) => `계좌 110-234-56789${i}`)}`;
    expect(marks(both(4, 4))).toEqual([[5, "card", 4], [5, "account", 4]]);
    expect(marks(both(4, 1))).toEqual([[5, "card", 4], [5, "account", 1]]);
    expect(marks(both(2, 2))).toEqual([]);
  });

  it("are told in values parted by commas as in cells", () => {
    expect(marks(`이름,계좌번호,금액\n${many(5, (i) => `김하나,110-234-56789${i},"1,000"`)}`, {}, "목록.csv")).toEqual([[5, "account", 5]]);
  });

  it("not telephone, business or order numbers", () => {
    expect(marks(`은행 담당\n${many(9, (i) => `은행 010-1234-567${i} 123-45-6789${i} 2026-12-2${i}`)}`)).toEqual([]);
    expect(marks(many(60, (i) => `4000123456789${100 + i}`))).toEqual([]);
  });
});

it("the deployment's words and forms count too", () => {
  expect(marks("사번 AB-1234 입니다", { forms: ["AB-####"] })).toEqual([[5, "form", 1]]);
  expect(marks("XAB-1234, AB-12345", { forms: ["AB-####"] })).toEqual([]);
  expect(marks("사외 금지\n본문", { words: ["사외 금지"] })).toEqual([[4, "confidential", 1]]);
  expect(nameMarked("알파계획 초안.pptx", ["알파계획"])).toBe(true);
});

it("what it tells holds none of what it found", () => {
  const found = judge({ name: "a.txt", text: told("900101-1234567 김하나"), now: NOW });
  expect(JSON.stringify(found)).toBe('{"outcome":"ask","marks":[{"row":5,"kind":"resident","count":1}]}');
});

it.each([
  ["one line of numbers", "110-234-567890\t".repeat(40_000)],
  ["dashes", "1-".repeat(600_000)],
  ["blanks", " ".repeat(1_000_000)],
  ["open brackets", "[대외 ".repeat(200_000)],
  ["words for a grade", "정보 사내 ".repeat(200_000)],
  ["blanks after a grade", `보안등급${" ".repeat(60_000)}`],
  ["tabs after a grade", `보안등급${"\t".repeat(60_000)}`],
  ["blanks in the head of a column", `이름\t법인${" ".repeat(60_000)}\n김하나\t900101-1234567`],
])("a long text of %s is judged soon", (_what, text) => {
  const at = performance.now();
  judge({ name: "a.csv", text: told(text), now: NOW });
  expect(performance.now() - at).toBeLessThan(4_000);
});
