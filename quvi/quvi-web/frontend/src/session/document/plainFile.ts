import type { Sheet, SheetRow } from './document';

/** 서버의 손을 빌리지 않고 화면이 바로 읽는 파일 — 글과 CSV. */

// 이만큼만 받아 그린다 — 수백 MB 의 로그를 눌러도 받는 것은 앞부분이다.
export const MAX_SHOWN_BYTES = 512 * 1024;
// 엑셀 시트가 보이는 범위와 같다.
const MAX_ROWS = 1000;
export const MAX_COLUMNS = 100;

export interface PlainText {
  text: string;
  /** 앞부분만이다. */
  cut: boolean;
}

/** 응답의 앞부분만 받는다 — 상한을 넘으면 나머지는 끊는다. */
async function headOf(res: Response, limit: number): Promise<{ bytes: Uint8Array; cut: boolean }> {
  const reader = res.body?.getReader();
  if (reader === undefined) return { bytes: new Uint8Array(), cut: false };
  const parts: Uint8Array[] = [];
  let size = 0;
  while (size <= limit) {
    const { done, value } = await reader.read();
    if (done) break;
    parts.push(value);
    size += value.length;
  }
  const cut = size > limit;
  if (cut) void reader.cancel().catch(() => undefined);
  const bytes = new Uint8Array(size);
  let at = 0;
  for (const part of parts) {
    bytes.set(part, at);
    at += part.length;
  }
  return { bytes: cut ? bytes.subarray(0, limit) : bytes, cut };
}

/**
 * 바이트를 글로 — 글이 아니면 null. 이름은 보지 않는다: 확장자가 없거나 처음 보는 것이어도 글이면 읽힌다.
 *
 * @param cut 끝이 잘렸다 — 마지막 글자가 반만 왔어도 깨진 글로 보지 않는다
 */
export function decodeText(bytes: Uint8Array, cut = false): string | null {
  const read = (encoding: string): string | null => {
    try {
      return new TextDecoder(encoding, { fatal: true }).decode(bytes, { stream: cut });
    } catch {
      return null;
    }
  };
  if (bytes[0] === 0xff && bytes[1] === 0xfe) return read('utf-16le');
  if (bytes[0] === 0xfe && bytes[1] === 0xff) return read('utf-16be');
  if (bytes.includes(0)) return null;
  const utf8 = read('utf-8');
  if (utf8 !== null) return utf8;
  // 한국어 Excel 이 저장한 CSV 는 아직 EUC-KR(CP949)이다. 글에 없는 제어 문자가 있으면 우연히 읽힌 것이다.
  const korean = read('euc-kr');
  return korean === null || /[\x01-\x08\x0e-\x1a\x1c-\x1f]/.test(korean) ? null : korean;
}

/** 파일의 글 — 글이 아니면 null. `limit` 을 넘으면 앞부분이고, 줄 가운데서 끊지 않는다. */
export async function readText(res: Response, limit = MAX_SHOWN_BYTES): Promise<PlainText | null> {
  const { bytes, cut } = await headOf(res, limit);
  const text = decodeText(bytes, cut);
  if (text === null) return null;
  const end = cut ? text.lastIndexOf('\n') : -1;
  return { text: end > 0 ? text.slice(0, end + 1) : text, cut };
}

/** 머리줄에 가장 많이 나온 것 — 쉼표를 소수점으로 쓰는 곳의 Excel 은 CSV 를 `;` 로 나눈다. */
function separatorOf(text: string): string {
  const head = text.slice(0, /[\r\n]|$/.exec(text)!.index).replace(/"[^"]*"/g, '');
  return [',', ';', '\t'].reduce((best, s) => (head.split(s).length > head.split(best).length ? s : best));
}

/** CSV·TSV 를 엑셀의 시트 하나와 같은 모양으로 — 큰따옴표 안의 줄바꿈과 구분자는 값이다. */
export function sheetOfCsv({ text, cut }: PlainText, tabs = false): Sheet {
  const separator = tabs ? '\t' : separatorOf(text);
  const rows: SheetRow[] = [];
  let cells: NonNullable<SheetRow['cells']> = [];
  let more = cut;
  let column = 0;
  let n = 1;
  let at = 0;
  const widths: number[] = [];
  const put = (value: string) => {
    if (column >= MAX_COLUMNS) more = true;
    else if (value !== '') {
      cells.push({ at: column, text: value });
      widths[column] = Math.max(widths[column] ?? 0, widthOf(value));
    }
    column++;
  };
  while (at < text.length) {
    if (n > MAX_ROWS) {
      more = true;
      break;
    }
    let value = '';
    if (text[at] === '"') {
      at++;
      for (;;) {
        const close = text.indexOf('"', at);
        value += text.slice(at, close < 0 ? text.length : close);
        at = close < 0 ? text.length : close + 1;
        if (text[at] !== '"' || close < 0) break;
        value += '"';
        at++;
      }
    }
    const start = at;
    while (at < text.length && text[at] !== separator && text[at] !== '\n' && text[at] !== '\r') at++;
    put(value + text.slice(start, at));
    if (text[at] === separator) {
      at++;
      if (at < text.length) continue;
      put('');
    } else if (text[at] === '\r' && text[at + 1] === '\n') at += 2;
    else at++;
    if (cells.length > 0) rows.push({ n, cells });
    cells = [];
    column = 0;
    n++;
  }
  return { name: '', rows, more, columns: Array.from(widths, (w, i) => ({ at: i, width: Math.min(Math.max(w ?? 0, 6), 40) })) };
}

/** 칸이 차지할 글자 수 — 한글은 두 칸이고, 여러 줄이면 가장 긴 줄이다. */
function widthOf(value: string): number {
  let widest = 0;
  for (const line of value.slice(0, 200).split('\n')) {
    let w = 0;
    for (const c of line) w += c > '\u10ff' ? 1.8 : 1;
    widest = Math.max(widest, w);
  }
  return widest;
}
