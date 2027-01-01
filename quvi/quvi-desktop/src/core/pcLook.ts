// What marks a file of this PC as one to ask the person about before it leaves (docs/spec/pc_files.md PCF-I6), from its name and
// the words the helper got out of it (main/pcFiles/lookText.ts). Pure. It tells which row marked the file and how many it
// found, never what it found. It misses what nothing marks (PCF-A5).
import { looksSecret } from "./pcAsks";

/** What the deployment adds (PCF-C5). `forms`: `#` is one digit, the rest as it stands. */
export interface LookPolicy {
  words: readonly string[];
  labels: readonly string[];
  forms: readonly string[];
  unreadable: "ask" | "run";
}

export const LOOK_POLICY: LookPolicy = { words: [], labels: [], forms: [], unreadable: "ask" };

/** What the helper told of a file. `partial`: something in it was not read. Cells are parted by a tab, rows by a line end. */
export interface LookedText {
  state: "text" | "locked" | "unreadable";
  text: string;
  labels: readonly { id: string; name: string | null }[];
  partial: boolean;
}

export type MarkKind = "secret-name" | "name" | "key" | "label" | "confidential" | "resident" | "card" | "account" | "form";

export interface Mark {
  /** The row of PCF-I6 that asks. */
  row: 2 | 3 | 4 | 5;
  kind: MarkKind;
  /** How many were found; 1 where they are not counted. */
  count: number;
}

export interface Found {
  /** PCF-I6 row 1, rows 2 to 5, row 6, row 7. A file with a mark is asked for that mark also when part of it was not read. */
  outcome: "locked" | "ask" | "unreadable" | "clean";
  marks: Mark[];
}

/** From how many card and account numbers together on a file is asked for. */
export const MANY = 5;

const escaped = (s: string): string => s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");

/** One form of each letter: wide digits, dashes of every kind, and nothing that is not seen. */
const even = (s: string): string =>
  s
    .normalize("NFKC")
    .replace(/[\u00ad\u200b-\u200f\u2060\ufeff]/g, "")
    .replace(/[\u2010-\u2015\u2212\u2043\u30fc]/g, "-");

// Of papers, so that "인사말" or "제품 평가" is none of them.
const NAME_KO =
  /급여|연봉|임금|상여|성과급|퇴직금|원천징수|연말정산|인사\s*(?:평가|고과|기록|발령|위원회|카드)|(?:근무|업적|역량|다면|개인)\s*평가|고과|징계|해고|권고사직|진단서|소견서|진료|건강\s*검진|건강진단|병력|처방전|장애인|주민등록|주민번호|등본|초본|가족관계|혼인관계|여권|신분증|운전면허|통장|계좌|카드번호|이력서|자기소개서|입사지원|개인정보|신용정보|대외비|기밀|극비|비공개|고소장|소장(?![가-힣])|합의서/;
const NAME_EN = /(?<![a-z])(?:salary|salaries|payroll|payslip|compensation|appraisal|passport|resume|cv|diagnosis|medical|bank\s*account|confidential|secret|ssn)(?![a-z])/i;

/** Row 2, by the name alone — what a find tells by number only. */
export function nameMarked(name: string, words: readonly string[] = []): boolean {
  const n = even(name);
  const low = n.toLowerCase();
  return looksSecret(n, null) || paperName(n) || words.some((w) => low.includes(even(w).toLowerCase()));
}

// `_` parts words in a file's name as a space does.
const paperName = (n: string): boolean => NAME_KO.test(n.replaceAll("_", " ")) || NAME_EN.test(n.replaceAll("_", " "));

const LABEL = /confidential|secret|restricted|대외비|기밀|극비|비밀|비공개/i;
const LABEL_NOT = /non[-\s]?confidential|not\s+confidential|unrestricted/i;

function labelled(labels: LookedText["labels"], named: readonly string[]): number {
  if (named.length === 0) return labels.filter((l) => l.name !== null && LABEL.test(l.name) && !LABEL_NOT.test(l.name)).length;
  const counts = new Set(named.map((n) => n.trim().toLowerCase()));
  return labels.filter((l) => counts.has(l.id.toLowerCase()) || (l.name !== null && counts.has(l.name.trim().toLowerCase()))).length;
}

const SECRECY = "대외비|극비|기밀|비밀|비공개|confidential|strictly confidential|top secret|secret";
const OF = "(?:(?:사내|회사|당사|영업|업무|company|private|and|&|strictly|highly|internal)\\s*)*";
const PAPER = "(?:\\s*(?:문서|자료|정보|사항|document|information))?";
// A mark stands by itself or in brackets, or after the word for its grade. In the middle of a sentence it speaks of secrecy, as
// every contract does.
const MARK_ALONE = new RegExp(`^${OF}(?:${SECRECY})${PAPER}$`, "i");
const MARK_IN_BRACKETS = new RegExp(`[[(<{【〈《「『]\\s*${OF}(?:${SECRECY})${PAPER}\\s*[\\])>}】〉》」』]`, "i");
// What may stand in one place only is told once: two runs of blanks side by side take the square of their length to tell apart.
const MARK_GRADE = new RegExp(`(?:보안|문서|기밀|비밀|정보)\\s*(?:등급|구분|분류)\\s*(?:[:-]\\s*)?${OF}(?:${SECRECY}|[1-3I]급)(?![가-힣])`, "i");
const MARK_BANNER = /(?:^|[^\w])CONFIDENTIAL(?!\w)/;

function secrecy(text: string, words: readonly string[]): number {
  let n = 0;
  const own = words.length > 0 ? new RegExp(`^(?:${words.map((w) => escaped(even(w).trim())).join("|")})$`, "i") : null;
  for (const line of text.split("\n")) {
    // A box left empty says what the paper is not.
    const s = line.replace(/[□☐]\s*[^\s□☐■☑▣]+/g, " ");
    if (MARK_GRADE.test(s) || MARK_IN_BRACKETS.test(s)) {
      n++;
      continue;
    }
    for (const cell of s.split(/\t|\s[|/·-]\s|[|·]/)) {
      if (cell.length > 80) continue;
      const bare = cell.replace(/[^\p{L}\s&]/gu, " ").replace(/\s+/g, " ").trim();
      if (bare !== "" && (MARK_ALONE.test(bare) || own?.test(bare) || MARK_ALONE.test(bare.replace(/(?<=[가-힣]) (?=[가-힣])/g, "")) || (MARK_BANNER.test(cell) && cell.length <= 60))) n++;
    }
  }
  return n;
}

// Numbers are parted from others of their kind by anything but a letter, a digit or a dash.
const RESIDENT = /(?<![\w-])(\d{2})(\d{2})(\d{2})( ?- ?| |)([1-8])\d{6}(?![\w-])/g;
const RESIDENT_WORD = /주민|외국인\s*등록|생년월일|거소\s*신고|resident/i;
const COMPANY_WORD = /법인\s*(?:등록\s*)?(?:번호|No)/i;

const DAYS = [31, 29, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];
/** Nobody older is met: `110111-1…`, a company's number, would be somebody born in 1911. */
const OLDEST = 110;

function born(yy: number, mm: number, dd: number, seventh: number, now: Date): boolean {
  const year = (seventh === 1 || seventh === 2 || seventh === 5 || seventh === 6 ? 1900 : 2000) + yy;
  if (mm < 1 || mm > 12 || dd < 1 || dd > DAYS[mm - 1]!) return false;
  if (mm === 2 && dd === 29 && (year % 4 !== 0 || (year % 100 === 0 && year % 400 !== 0))) return false;
  return new Date(year, mm - 1, dd) <= now && now.getFullYear() - year <= OLDEST;
}

/** A Korean product's bar code: 880 at its head and its own last digit. */
function barcode(d: string): boolean {
  const sum = [...d].reduce((n, c, i) => n + Number(c) * (i % 2 === 0 ? 1 : 3), 0);
  return d.startsWith("880") && sum % 10 === 0;
}

/** The words that say what a number at `at` is: before it in its row, and at the head of its column. */
type Beside = (at: number) => string;

function besideIn(text: string): Beside {
  let start = 0;
  let end = -1;
  let column = 0;
  let from = 0;
  let tabbed = false;
  let heads: string[] = [];
  /** The last line of words, for a paper whose cells are not told apart. */
  let above = "";
  const past = (): void => {
    const line = text.slice(start, end);
    const blank = line.trim() === "";
    if (blank) heads = [];
    if (blank) above = "";
    else if (!/\d{4}/.test(line)) {
      above = line.slice(0, 200);
      // A row of words over rows of numbers is their head.
      heads = line.split("\t").map((c) => c.slice(0, 200));
      if (heads.filter((c) => c.trim() !== "").length < 2) heads = [];
    }
  };
  return (at) => {
    while (at > end) {
      if (end >= 0) past();
      start = end + 1;
      const next = text.indexOf("\n", start);
      end = next < 0 ? text.length : next;
      column = 0;
      from = start;
      const tab = text.indexOf("\t", start);
      tabbed = tab >= 0 && tab < end;
    }
    // Asked for in the order they stand, so each tab is counted once.
    for (; from < at; from++) if (text.charCodeAt(from) === 9) column++;
    const head = heads.length > 0 && tabbed ? (heads[column] ?? "") : above;
    return `${head}\n${text.slice(Math.max(start, at - 60), at)}`;
  };
}

function residents(text: string, now: Date): number {
  const beside = besideIn(text);
  const seen = new Set<string>();
  const bare: string[] = [];
  let likely = 0;
  let dashed = 0;
  for (const m of text.matchAll(RESIDENT)) {
    const [whole, yy, mm, dd, by, seventh] = m as unknown as [string, string, string, string, string, string];
    if (!born(Number(yy), Number(mm), Number(dd), Number(seventh), now)) {
      if (by === "") bare.push(whole);
      continue;
    }
    const words = beside(m.index);
    if (COMPANY_WORD.test(words)) continue;
    const d = whole.replace(/\D/g, "");
    if (RESIDENT_WORD.test(words)) seen.add(d);
    else if (by === "") {
      if (barcode(d)) continue;
      bare.push(whole);
      likely++;
      seen.add(d);
    } else {
      seen.add(d);
      dashed++;
    }
  }
  // A long row of thirteen-digit numbers of which few could be somebody's is a row of something else.
  if (bare.length >= 10 && likely * 2 < bare.length && dashed === 0 && seen.size === likely) return 0;
  // In two cells of a row, under a word that says so.
  const split = besideIn(text);
  for (const m of text.matchAll(/(?<![\w-])(\d{2})(\d{2})(\d{2})\t-?\t?([1-8])\d{6}(?![\w-])/g)) {
    if (RESIDENT_WORD.test(split(m.index)) && born(Number(m[1]), Number(m[2]), Number(m[3]), Number(m[4]), now)) seen.add(m[0].replace(/\D/g, ""));
  }
  return seen.size;
}

const CARD = /(?<![\w-])(?:[3-69]\d{3}([- ]?)\d{4}\1\d{4}\1\d{4}|3[47]\d{2}([- ]?)\d{6}\2\d{5})(?![\w-])/g;
const CARD_WORD = /카드|card/i;

function luhn(d: string): boolean {
  let sum = 0;
  for (let i = 0; i < d.length; i++) {
    const n = Number(d[d.length - 1 - i]) * (i % 2 === 0 ? 1 : 2);
    sum += n > 9 ? n - 9 : n;
  }
  return sum % 10 === 0;
}

function cards(text: string): Set<string> {
  const beside = besideIn(text);
  const seen = new Set<string>();
  let all = 0;
  let named = 0;
  for (const m of text.matchAll(CARD)) {
    const d = m[0].replace(/\D/g, "");
    all++;
    if (!luhn(d)) continue;
    seen.add(d);
    if (CARD_WORD.test(beside(m.index))) named++;
  }
  // One number in ten of any kind passes the check, so a row of order numbers holds some that do.
  return named > 0 || seen.size * 2 >= all ? seen : new Set();
}

const ACCOUNT = /(?<![\w-])\d{2,6}(?:-\d{1,8}){1,3}(?![\w-])|(?<![\w-])\d{10,14}(?![\w-])/g;
const ACCOUNT_WORD = /계좌|통장|입금|예금|가상\s*계좌|은행|농협|수협|신협|새마을금고|우체국|account/i;
const PHONE = /^(?:0\d{1,2}-?\d{3,4}-?\d{4}|1[568]\d{2}-?\d{4}|0?1[016-9]-?\d{3,4}-?\d{4})$/;
const OTHER_NUMBER = /^(?:\d{3}-\d{2}-\d{5}|(?:19|20)\d{2}-\d{1,2}-\d{1,2}|\d{6}-\d{7})$/;

function accounts(text: string, but: ReadonlySet<string>): number {
  const beside = besideIn(text);
  const seen = new Set<string>();
  for (const m of text.matchAll(ACCOUNT)) {
    const d = m[0].replace(/\D/g, "");
    if (d.length < 10 || d.length > 16 || PHONE.test(m[0]) || OTHER_NUMBER.test(m[0]) || but.has(d)) continue;
    if (ACCOUNT_WORD.test(beside(m.index))) seen.add(d);
  }
  return seen.size;
}

function formed(text: string, forms: readonly string[]): number {
  let n = 0;
  for (const f of forms) {
    if (f.trim() === "") continue;
    // A form is written as people write the number: its first and last letters are not in the middle of another one.
    const as = even(f).split("#").map(escaped).join("\\d");
    n += [...text.matchAll(new RegExp(`(?<![\\p{L}\\d])${as}(?![\\p{L}\\d])`, "giu"))].length;
  }
  return n;
}

export function judge(file: { name: string; text: LookedText; policy?: LookPolicy; now?: number }): Found {
  const { name, text: told } = file;
  const policy = file.policy ?? LOOK_POLICY;
  if (told.state === "locked") return { outcome: "locked", marks: [] };
  const marks: Mark[] = [];
  const mark = (row: Mark["row"], kind: MarkKind, count: number): void => {
    if (count > 0) marks.push({ row, kind, count });
  };
  const n = even(name);
  if (looksSecret(n, null)) mark(2, "secret-name", 1);
  else if (nameMarked(name, policy.words)) mark(2, "name", 1);
  mark(4, "label", labelled(told.labels, policy.labels));
  if (told.state === "text") {
    // In a file of values parted by commas a comma parts cells as a tab does.
    const text = /\.csv$/i.test(n) ? even(told.text).replace(/"[^"]*"|,/g, (m) => (m === "," ? "\t" : m)) : even(told.text);
    if (looksSecret("", text)) mark(3, "key", 1);
    mark(4, "confidential", secrecy(text, policy.words));
    mark(5, "resident", residents(text, new Date(file.now ?? Date.now())));
    const card = cards(text);
    const account = accounts(text, card);
    if (card.size + account >= MANY) {
      mark(5, "card", card.size);
      mark(5, "account", account);
    }
    mark(5, "form", formed(text, policy.forms));
  }
  marks.sort((a, b) => a.row - b.row);
  if (marks.length > 0) return { outcome: "ask", marks };
  return { outcome: told.state === "unreadable" || told.partial ? "unreadable" : "clean", marks };
}
