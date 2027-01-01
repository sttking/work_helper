// web_quvi chat-js/chat/db-sql-context.js 를 옮긴 것.
/**
 * SQL 편집기 자동완성의 문맥 판정 — 커서 자리에 무엇이 올 수 있나(테이블·컬럼·값·조인 조건).
 *
 * <b>파서가 아니라 토큰 훑기다.</b> 편집 중인 문장은 거의 언제나 문법상 틀려 있어서(반쯤 쓴 이름,
 * 안 닫힌 괄호) 문장 전체가 맞아야 답하는 파서는 정확히 도움이 필요한 순간에 입을 닫는다. 여기서는
 * 다른 곳이 틀려 있어도 커서가 선 절(clause)과 그 절이 보는 FROM 목록만 맞으면 된다.
 *
 * Monaco 를 모른다 — 입력은 문자열과 오프셋, 출력은 값이다. 한 번 부르는 비용은 문서 길이에 선형이고
 * (편집기 입력 상한 20,000자) 입력마다 불러도 되는 크기다.
 */

/** 이름으로 쓰일 일이 없는 예약어만. 여기 든 단어는 별칭·컬럼 자리에서 이름으로 읽히지 않는다. */
const KEYWORDS = new Set([
  'SELECT', 'FROM', 'WHERE', 'JOIN', 'INNER', 'LEFT', 'RIGHT', 'FULL', 'OUTER', 'CROSS', 'NATURAL',
  'ON', 'USING', 'GROUP', 'ORDER', 'BY', 'HAVING', 'LIMIT', 'OFFSET', 'UNION', 'ALL', 'INTERSECT',
  'EXCEPT', 'MINUS', 'WITH', 'AS', 'AND', 'OR', 'NOT', 'IN', 'IS', 'NULL', 'LIKE', 'ILIKE', 'BETWEEN',
  'EXISTS', 'CASE', 'WHEN', 'THEN', 'ELSE', 'END', 'DISTINCT', 'INTO', 'VALUES', 'UPDATE', 'SET',
  'DELETE', 'INSERT', 'QUALIFY', 'OVER', 'PARTITION', 'FETCH', 'TOP', 'ASC', 'DESC', 'LATERAL',
  'RECURSIVE', 'WINDOW',
]);

/** 뒤에 오는 것의 종류를 바꾸는 절. 절 안에서는 마지막으로 나온 것이 커서 자리를 정한다. */
const CLAUSES = new Set([
  'SELECT', 'FROM', 'JOIN', 'ON', 'USING', 'WHERE', 'GROUP', 'ORDER', 'HAVING', 'LIMIT', 'OFFSET',
  'QUALIFY', 'SET', 'INTO', 'UPDATE', 'VALUES', 'WINDOW', 'FETCH',
]);

/** 한 문장 안에서 SELECT 를 새로 시작하는 경계 — 앞 SELECT 의 FROM 목록은 뒤에서 안 보인다. */
const SET_OPERATORS = new Set(['UNION', 'INTERSECT', 'EXCEPT', 'MINUS']);

const TWO_CHAR_OPS = new Set(['<=', '>=', '<>', '!=', '||', '::']);
const COMPARISON = new Set(['=', '<', '>', '<=', '>=', '<>', '!=']);

const IDENT_START = /[\p{L}_]/u;
const IDENT_PART = /[\p{L}\p{N}_$#]/u;

export interface TokenizeOptions {
  bracketQuotes?: boolean;
  hashComments?: boolean;
  doubleQuoteStrings?: boolean;
  backslashEscapes?: boolean;
  backtickPaths?: boolean;
}

export interface PathSpan {
  start: number;
  end: number;
  open: boolean;
}

export interface Token {
  type: 'comment' | 'string' | 'ident' | 'keyword' | 'number' | 'op' | 'punct';
  start: number;
  end: number;
  /** comment·number 에는 없다. */
  value?: string;
  upper?: string;
  line?: boolean;
  open?: boolean;
  quoted?: string;
  path?: PathSpan;
}

export interface Block {
  start: number;
  end: number;
}

export interface Output {
  star?: boolean;
  qualifier?: string | null;
  name?: string;
}

export interface Ref {
  kind: 'table' | 'derived' | 'cte';
  name: string | null;
  schema?: string | null;
  alias?: string | null;
  startIdx?: number;
  endIdx?: number;
  viaJoin?: boolean;
  block?: Block | null;
  refs?: Ref[];
  outputs?: Output[];
  columns?: { name: string }[] | null;
}

export interface Cte extends Ref {
  kind: 'cte';
  name: string;
}

export interface Word {
  start: number;
  end: number;
  needle: string;
  quote: string;
  inPath?: boolean;
  closePath?: string;
  openString?: boolean;
  stringQuote?: string;
}

export interface Compare {
  column: string;
  qualifier: string | null;
  /** `컬럼 IN (…` 목록 안인가 — 코드 여럿을 한 번에 넣을 수 있는 자리다. */
  inList: boolean;
}

export type ContextKind = 'table' | 'join-table' | 'join-condition' | 'member' | 'column' | 'value' | 'keyword';

export interface AnalyzedContext {
  kind: ContextKind;
  word: Word;
  refs: Ref[];
  outerRefs: Ref[];
  ctes: Cte[];
  qualifier?: string[];
  preferred?: string[];
  priorRefs?: Ref[];
  joinTarget?: Ref | null;
  clause?: string;
  afterExpression?: boolean;
  compare?: Compare | null;
}

export interface NoContext {
  kind: 'none';
  word?: undefined;
  refs?: undefined;
  outerRefs?: undefined;
  ctes?: undefined;
}

export type SqlContext = AnalyzedContext | NoContext;

function isIdentStart(ch: string, code: number): boolean {
  if ((code >= 65 && code <= 90) || (code >= 97 && code <= 122) || code === 95) return true;
  return code > 127 && IDENT_START.test(ch);
}

function isIdentPart(ch: string, code: number): boolean {
  if ((code >= 65 && code <= 90) || (code >= 97 && code <= 122) || (code >= 48 && code <= 57)
    || code === 95 || code === 36 || code === 35) return true;
  return code > 127 && IDENT_PART.test(ch);
}

const BRACKET_DIALECTS = new Set(['MSSQL', 'SYBASE']);
const HASH_COMMENT_DIALECTS = new Set(['MYSQL', 'MARIA', 'BIGQUERY']);

/** 소스의 db 종류(quvi `DbType` 이름) → {@link tokenize} 의 방언 옵션. 모르는 종류는 전부 끈다. */
export function dialectOptions(dbType: string | null | undefined): Required<TokenizeOptions> {
  const bigQuery = dbType === 'BIGQUERY';
  return {
    bracketQuotes: BRACKET_DIALECTS.has(dbType ?? ''),
    hashComments: HASH_COMMENT_DIALECTS.has(dbType ?? ''),
    doubleQuoteStrings: bigQuery,
    backslashEscapes: bigQuery,
    backtickPaths: bigQuery,
  };
}

/**
 * @param bracketQuotes `[이름]` 을 식별자로 읽나. MSSQL 계열에서만 참이다 — 다른 방언에서 `[` 는 배열
 *        첨자라 식별자로 읽으면 뒤 문장 전체가 이름 하나로 먹힌다.
 * @param doubleQuoteStrings `"…"` 를 문자열로 읽나(BigQuery). 거짓이면 식별자다.
 * @param backtickPaths 백틱 하나가 경로 전체를 감쌀 수 있나(BigQuery `` `project.dataset.table` ``). 참이면 그
 *        토큰을 점으로 갈라 이름·`.` 토큰들로 낸다 — 이름 토큰의 범위는 따옴표 안쪽이고 `path` 가 감싼 토큰 전체다.
 */
export function tokenize(text: string, {
  bracketQuotes = false, hashComments = false, doubleQuoteStrings = false, backslashEscapes = false,
  backtickPaths = false,
}: TokenizeOptions = {}): Token[] {
  const tokens: Token[] = [];
  const n = text.length;
  let i = 0;
  while (i < n) {
    const ch = text[i];
    const code = text.charCodeAt(i);
    if (code <= 32 || code === 160 || code === 0x3000) {
      i++;
      continue;
    }
    const next: string | undefined = text[i + 1];
    if ((ch === '-' && next === '-') || (ch === '#' && hashComments)) {
      let end = text.indexOf('\n', i);
      if (end < 0) end = n;
      tokens.push({ type: 'comment', line: true, start: i, end });
      i = end;
      continue;
    }
    if (ch === '/' && next === '*') {
      const close = text.indexOf('*/', i + 2);
      const end = close < 0 ? n : close + 2;
      tokens.push({ type: 'comment', open: close < 0, start: i, end });
      i = end;
      continue;
    }
    if (ch === "'" || (ch === '"' && doubleQuoteStrings)) {
      let j = i + 1;
      let closed = false;
      while (j < n) {
        if (text[j] === '\\' && backslashEscapes) {
          j += 2;
          continue;
        }
        if (text[j] === ch) {
          if (text[j + 1] === ch) {
            j += 2;
            continue;
          }
          closed = true;
          j++;
          break;
        }
        j++;
      }
      j = Math.min(j, n);
      let value = text.slice(i + 1, closed ? j - 1 : j).split(ch + ch).join(ch);
      if (backslashEscapes) value = value.replace(/\\(.)/g, '$1');
      tokens.push({ type: 'string', open: !closed, start: i, end: j, value });
      i = j;
      continue;
    }
    if (ch === '"' || ch === '`' || (ch === '[' && bracketQuotes)) {
      const closeCh = ch === '[' ? ']' : ch;
      let j = i + 1;
      let closed = false;
      while (j < n) {
        if (text[j] === closeCh) {
          closed = true;
          j++;
          break;
        }
        j++;
      }
      const value = text.slice(i + 1, closed ? j - 1 : j);
      if (ch === '`' && backtickPaths && value.includes('.')) {
        pushPath(tokens, text, { start: i, end: j, open: !closed });
      } else {
        tokens.push({ type: 'ident', quoted: ch, open: !closed, start: i, end: j, value, upper: '' });
      }
      i = j;
      continue;
    }
    if ((code >= 48 && code <= 57) || (ch === '.' && next !== undefined && next >= '0' && next <= '9')) {
      let j = i + 1;
      while (j < n && /[0-9.eE]/.test(text[j])) j++;
      tokens.push({ type: 'number', start: i, end: j });
      i = j;
      continue;
    }
    if (isIdentStart(ch, code)) {
      let j = i + 1;
      while (j < n && isIdentPart(text[j], text.charCodeAt(j))) j++;
      const value = text.slice(i, j);
      const upper = value.toUpperCase();
      tokens.push({ type: KEYWORDS.has(upper) ? 'keyword' : 'ident', start: i, end: j, value, upper });
      i = j;
      continue;
    }
    const two = next === undefined ? ch : ch + next;
    if (TWO_CHAR_OPS.has(two)) {
      tokens.push({ type: 'op', start: i, end: i + 2, value: two });
      i += 2;
      continue;
    }
    tokens.push({ type: 'punct', start: i, end: i + 1, value: ch });
    i++;
  }
  return tokens;
}

/**
 * 백틱 하나에 든 경로를 이름·`.` 토큰으로 편다 — 그래야 `` `dataset.table` `` 이 `dataset.table` 과 같은 체인으로
 * 읽혀 FROM 목록·`x.` 자리·카탈로그 조회가 그대로 돈다. 빈 조각(`` `ds.` `` 의 점 뒤)은 내지 않는다.
 */
function pushPath(tokens: Token[], text: string, path: PathSpan): void {
  const innerEnd = path.open ? path.end : path.end - 1;
  let s = path.start + 1;
  for (let k = s; k <= innerEnd; k++) {
    if (k < innerEnd && text[k] !== '.') continue;
    if (k > s) {
      tokens.push({ type: 'ident', quoted: '`', path, start: s, end: k, value: text.slice(s, k), upper: '' });
    }
    if (k < innerEnd) tokens.push({ type: 'punct', path, start: k, end: k + 1, value: '.' });
    s = k + 1;
  }
}

const isPunct = (t: Token | undefined, value: string): boolean =>
  !!t && (t.type === 'punct' || t.type === 'op') && t.value === value;
const isKeyword = (t: Token | undefined, upper: string): boolean => !!t && t.type === 'keyword' && t.upper === upper;
const isName = (t: Token | undefined): t is Token & { value: string } => !!t && t.type === 'ident';

function isComparison(t: Token | undefined | null): boolean {
  if (!t) return false;
  if ((t.type === 'punct' || t.type === 'op') && COMPARISON.has(t.value!)) return true;
  return t.type === 'keyword' && (t.upper === 'LIKE' || t.upper === 'ILIKE');
}

/** 괄호 짝. 안 닫힌 `(` 는 -1 — 문장 끝까지 이어진다고 읽는다. */
function matchParens(tokens: Token[]): number[] {
  const match = new Array<number>(tokens.length).fill(-1);
  const stack: number[] = [];
  tokens.forEach((t, k) => {
    if (isPunct(t, '(')) stack.push(k);
    else if (isPunct(t, ')') && stack.length > 0) {
      const open = stack.pop()!;
      match[open] = k;
      match[k] = open;
    }
  });
  return match;
}

function closeOf(match: number[], open: number, end: number): number {
  return match[open] === -1 ? end : match[open];
}

/** `a.b.c` 처럼 점으로 이은 이름. 끝 인덱스는 배타. */
function readChain(tokens: Token[], k: number, end: number): { parts: Token[]; next: number } {
  const parts = [tokens[k]];
  let j = k + 1;
  while (j + 1 < end && isPunct(tokens[j], '.') && isName(tokens[j + 1])) {
    parts.push(tokens[j + 1]);
    j += 2;
  }
  return { parts, next: j };
}

/**
 * 블록 [s, e) 의 FROM·JOIN 목록. 괄호 속(서브쿼리·함수 인자)은 한 덩어리로 건너뛰고, FROM 자리에 선
 * 서브쿼리만 파생 테이블로 남긴다.
 */
function parseRefs(tokens: Token[], match: number[], s: number, e: number): Ref[] {
  const refs: Ref[] = [];
  let clause: string | null = null;
  let expectRef = false;
  let k = s;
  while (k < e) {
    const t = tokens[k];
    if (isPunct(t, '(')) {
      const close = closeOf(match, k, e);
      if (expectRef) {
        const ref: Ref = {
          kind: 'derived', name: null, alias: null, startIdx: k, endIdx: close + 1,
          viaJoin: clause === 'JOIN', block: { start: k + 1, end: close },
        };
        const next = readAlias(tokens, e, ref, close + 1);
        refs.push(ref);
        expectRef = false;
        k = next;
        continue;
      }
      k = close + 1;
      continue;
    }
    if (t.type === 'keyword') {
      if (CLAUSES.has(t.upper!)) {
        clause = t.upper!;
        expectRef = clause === 'FROM' || clause === 'JOIN' || clause === 'UPDATE' || clause === 'INTO';
      } else if (t.upper !== 'LATERAL') {
        expectRef = false;
      }
      k++;
      continue;
    }
    if (isPunct(t, ',')) {
      expectRef = clause === 'FROM';
      k++;
      continue;
    }
    if (expectRef && isName(t)) {
      const { parts, next } = readChain(tokens, k, e);
      let j = next;
      // 테이블 함수(UNNEST(...) 등) — 인자는 건너뛴다.
      if (j < e && isPunct(tokens[j], '(')) j = closeOf(match, j, e) + 1;
      const last = parts[parts.length - 1];
      const ref: Ref = {
        kind: 'table', name: last.value!, schema: parts.length > 1 ? parts[parts.length - 2].value! : null,
        alias: null, startIdx: k, endIdx: j, viaJoin: clause === 'JOIN',
      };
      k = readAlias(tokens, e, ref, j);
      refs.push(ref);
      expectRef = false;
      continue;
    }
    expectRef = false;
    k++;
  }
  return refs;
}

function readAlias(tokens: Token[], e: number, ref: Ref, j: number): number {
  if (j < e && isKeyword(tokens[j], 'AS')) j++;
  if (j < e && isName(tokens[j])) {
    ref.alias = tokens[j].value!;
    j++;
  }
  ref.endIdx = j;
  return j;
}

type Item = Token | { type: 'group' };

/** 블록 [s, e) 가 SELECT 목록으로 내놓는 이름들. `*` 는 펼치지 않고 표시만 남긴다(펼치는 것은 컬럼을 아는 쪽). */
function selectOutputs(tokens: Token[], match: number[], s: number, e: number): Output[] {
  let k = s;
  while (k < e && !isKeyword(tokens[k], 'SELECT')) {
    k = isPunct(tokens[k], '(') ? closeOf(match, k, e) + 1 : k + 1;
  }
  if (k >= e) return [];
  k++;
  const outputs: Output[] = [];
  let item: Item[] = [];
  const flush = () => {
    if (item.length > 0) {
      const out = outputOf(item);
      if (out) outputs.push(out);
    }
    item = [];
  };
  while (k < e) {
    const t = tokens[k];
    if (t.type === 'keyword' && (CLAUSES.has(t.upper!) || SET_OPERATORS.has(t.upper!))) break;
    if (isPunct(t, '(')) {
      item.push({ type: 'group' });
      k = closeOf(match, k, e) + 1;
      continue;
    }
    if (isPunct(t, ',')) flush();
    else if (!isKeyword(t, 'DISTINCT') && !isKeyword(t, 'ALL')) item.push(t);
    k++;
  }
  flush();
  return outputs;
}

function asToken(item: Item | undefined): Token | undefined {
  return item && item.type !== 'group' ? item : undefined;
}

function outputOf(item: Item[]): Output | null {
  const last = asToken(item[item.length - 1]);
  const prev = asToken(item[item.length - 2]);
  if (isPunct(last, '*')) {
    const owner = asToken(item[item.length - 3]);
    return { star: true, qualifier: isPunct(prev, '.') && isName(owner) ? owner.value : null };
  }
  if (!isName(last)) return null;
  return { name: last.value };
}

/** 문장 머리의 `WITH a AS (...), b (x, y) AS (...)`. */
function parseCtes(tokens: Token[], match: number[], s: number, e: number): Cte[] {
  const ctes: Cte[] = [];
  let k = s;
  if (!isKeyword(tokens[k], 'WITH')) return ctes;
  k++;
  if (isKeyword(tokens[k], 'RECURSIVE')) k++;
  while (k < e && isName(tokens[k])) {
    const cte: Cte = { kind: 'cte', name: tokens[k].value!, columns: null, block: null };
    k++;
    if (isPunct(tokens[k], '(')) {
      const close = closeOf(match, k, e);
      cte.columns = tokens.slice(k + 1, close).filter(isName).map((t) => ({ name: t.value }));
      k = close + 1;
    }
    if (!isKeyword(tokens[k], 'AS')) break;
    k++;
    if (!isPunct(tokens[k], '(')) break;
    const close = closeOf(match, k, e);
    cte.block = { start: k + 1, end: close };
    ctes.push(cte);
    k = close + 1;
    if (!isPunct(tokens[k], ',')) break;
    k++;
  }
  return ctes;
}

/** 블록 안에서 커서가 든 SELECT 조각 — 집합 연산자가 가른다. */
function segmentOf(tokens: Token[], match: number[], block: Block, at: number): Block {
  let start = block.start;
  let end = block.end;
  let k = block.start;
  while (k < block.end) {
    const t = tokens[k];
    if (isPunct(t, '(')) {
      k = closeOf(match, k, block.end) + 1;
      continue;
    }
    if (t.type === 'keyword' && SET_OPERATORS.has(t.upper!)) {
      if (k < at) start = k + 1;
      else {
        end = k;
        break;
      }
    }
    k++;
  }
  return { start, end };
}

/** [s, at) 에서 괄호 밖의 마지막 절. GROUP·ORDER 는 BY 까지 와야 절이 연다. */
function clauseAt(tokens: Token[], match: number[], s: number, at: number): string | null {
  let clause: string | null = null;
  let k = s;
  while (k < at) {
    const t = tokens[k];
    if (isPunct(t, '(')) {
      const close = closeOf(match, k, at);
      if (close >= at) break;
      k = close + 1;
      continue;
    }
    if (t.type === 'keyword' && CLAUSES.has(t.upper!)) clause = t.upper!;
    k++;
  }
  return clause;
}

const NONE: NoContext = Object.freeze({ kind: 'none' as const });

/**
 * 커서 자리의 문맥.
 *
 * kind:
 * - `table`          FROM·INTO·UPDATE 뒤, FROM 목록의 쉼표 뒤
 * - `join-table`     JOIN 뒤
 * - `join-condition` ON 바로 뒤 — 조인 조건 통째와 컬럼
 * - `member`         `x.` 뒤 — `qualifier` 가 x(점으로 이은 앞부분 전부)
 * - `column`         SELECT·WHERE·GROUP BY·ORDER BY·HAVING·ON 안
 * - `value`          `컬럼 = '` 처럼 비교 대상 문자열 안
 * - `keyword`        테이블·별칭이 막 끝난 자리 등
 * - `none`           주석·숫자·별칭 자리 — 아무것도 내지 않는다
 *
 * @return `word` 는 바꿔 넣을 범위(오프셋)와 거르는 글자(`needle`, 따옴표 제외). `inPath` 면 백틱 경로 안이라
 *         이름을 인용 없이 넣고, 닫히지 않은 경로면 `closePath` 를 뒤에 붙인다.
 *         `refs` 는 커서 조각이 보는 FROM 목록, `outerRefs` 는 바깥 쿼리(상관 서브쿼리)의 것.
 */
export function analyze(text: string, offset: number, options: TokenizeOptions = {}): SqlContext {
  const all = tokenize(text, options);

  let cur: Token | null = null;
  for (const t of all) {
    if (t.start >= offset) break;
    if (offset <= t.end) cur = t;
  }
  if (cur?.type === 'comment' && (cur.line || cur.open || offset < cur.end)) return NONE;
  if (cur?.type === 'number') return NONE;

  let stmtStart = 0;
  let stmtEnd = all.length;
  for (let k = 0; k < all.length; k++) {
    if (!isPunct(all[k], ';')) continue;
    if (all[k].end <= offset) stmtStart = k + 1;
    else {
      stmtEnd = k;
      break;
    }
  }
  const tokens = all.slice(stmtStart, stmtEnd).filter((t) => t.type !== 'comment');
  const match = matchParens(tokens);

  const inString = cur?.type === 'string' && (cur.open || offset < cur.end) ? cur : null;
  const wordTok = !inString && (cur?.type === 'ident' || cur?.type === 'keyword') ? cur : null;
  const curIdx = cur ? tokens.indexOf(cur) : -1;

  let at: number;
  if (wordTok || inString) at = curIdx;
  else {
    at = 0;
    while (at < tokens.length && tokens[at].end <= offset) at++;
  }

  // 백틱 경로(`` `ds.tab| ``) 안 — 바꿀 범위는 그 조각뿐이고 따옴표는 이미 열려 있다.
  const path = cur?.path && offset > cur.path.start && (cur.path.open || offset < cur.path.end) ? cur.path : null;
  let word: Word;
  if (path) {
    const start = wordTok ? wordTok.start : offset;
    const end = wordTok ? wordTok.end : offset;
    word = {
      start, end, needle: text.slice(start, offset), quote: '',
      // 닫히지 않은 경로의 끝 조각을 고르면 경로를 닫아 준다.
      inPath: true, closePath: path.open && end === path.end ? '`' : '',
    };
  } else if (wordTok) {
    word = {
      start: wordTok.start,
      end: wordTok.end,
      needle: text.slice(wordTok.start + (wordTok.quoted ? 1 : 0), offset),
      quote: wordTok.quoted || '',
    };
  } else {
    word = { start: offset, end: offset, needle: '', quote: '' };
  }

  // 커서를 품은 괄호 중 쿼리인 것 — 바깥에서 안쪽 순서.
  const blocks: (Block & { open: number })[] = [{ start: 0, end: tokens.length, open: -1 }];
  for (let k = 0; k < at; k++) {
    if (!isPunct(tokens[k], '(')) continue;
    const close = match[k];
    if (close !== -1 && close < at) continue;
    const head = tokens[k + 1];
    if (isKeyword(head, 'SELECT') || isKeyword(head, 'WITH')) {
      blocks.push({ start: k + 1, end: close === -1 ? tokens.length : close, open: k });
    }
  }
  const block = blocks[blocks.length - 1];
  const seg = segmentOf(tokens, match, block, at);

  const ctes = parseCtes(tokens, match, 0, tokens.length);
  const cteRefs: Cte[] = ctes.map((c) => ({ ...c, kind: 'cte', refs: c.block ? blockRefs(tokens, match, c.block) : [],
    outputs: c.columns || (c.block ? selectOutputs(tokens, match, c.block.start, c.block.end) : []) }));

  const decorate = (ref: Ref): Ref => ref.kind !== 'derived' ? ref : {
    ...ref,
    refs: blockRefs(tokens, match, ref.block!),
    outputs: selectOutputs(tokens, match, ref.block!.start, ref.block!.end),
  };
  const refs = parseRefs(tokens, match, seg.start, seg.end)
    .filter((r) => !(wordTok && r.startIdx === curIdx))
    .map(decorate);
  const outerRefs: Ref[] = [];
  for (let b = blocks.length - 2; b >= 0; b--) {
    const outerSeg = segmentOf(tokens, match, blocks[b], blocks[b + 1].open);
    parseRefs(tokens, match, outerSeg.start, outerSeg.end).forEach((r) => outerRefs.push(decorate(r)));
  }

  const base = { word, refs, outerRefs, ctes: cteRefs };

  if (inString) {
    const compare = compareBefore(tokens, curIdx);
    if (!compare) return NONE;
    return {
      ...base,
      kind: 'value',
      compare,
      word: {
        start: inString.start + 1,
        end: inString.open ? offset : inString.end - 1,
        needle: text.slice(inString.start + 1, offset),
        quote: '',
        openString: inString.open,
        stringQuote: text[inString.start],
      },
    };
  }

  const last = at > block.start ? tokens[at - 1] : undefined;

  if (isPunct(last, '.')) {
    const qualifier: string[] = [];
    let k = at - 2;
    while (k >= block.start && isName(tokens[k])) {
      qualifier.unshift(tokens[k].value!);
      if (!isPunct(tokens[k - 1], '.')) break;
      k -= 2;
    }
    return qualifier.length === 0 ? NONE : { ...base, kind: 'member', qualifier };
  }

  const clause = clauseAt(tokens, match, seg.start, at);
  const joinTarget = [...refs].reverse().find((r) => r.viaJoin && r.endIdx! <= at) || null;
  const priorRefs = refs.filter((r) => r.endIdx! <= at && r !== joinTarget);

  if (isKeyword(last, 'AS')) return NONE;
  if (!clause) return { ...base, kind: 'keyword', preferred: ['SELECT', 'WITH'] };

  switch (clause) {
    case 'FROM':
    case 'INTO':
    case 'UPDATE':
      if (isKeyword(last, clause) || isKeyword(last, 'LATERAL') || isPunct(last, ',')) {
        return { ...base, kind: 'table', priorRefs };
      }
      return { ...base, kind: 'keyword', preferred: ['WHERE', 'JOIN', 'LEFT JOIN', 'INNER JOIN', 'GROUP BY', 'ORDER BY'] };
    case 'JOIN':
      if (isKeyword(last, 'JOIN')) return { ...base, kind: 'join-table', priorRefs };
      return { ...base, kind: 'keyword', preferred: ['ON', 'USING'] };
    case 'LIMIT':
    case 'OFFSET':
    case 'FETCH':
    case 'VALUES':
    case 'WINDOW':
      return NONE;
    case 'GROUP':
    case 'ORDER':
      if (isKeyword(last, clause)) return { ...base, kind: 'keyword', preferred: ['BY'] };
      break;
    default:
      break;
  }

  const afterExpression = endsExpression(last);

  return {
    ...base,
    kind: clause === 'ON' && isKeyword(last, 'ON') ? 'join-condition' : 'column',
    clause,
    afterExpression,
    compare: isComparison(last) ? compareBefore(tokens, at) : null,
    joinTarget,
    priorRefs,
    preferred: afterExpression ? afterExpressionKeywords(clause) : [],
  };
}

/** 식이 막 끝난 자리인가 — 그렇다면 다음은 새 이름이 아니라 이어 붙일 키워드일 공산이 크다. */
function endsExpression(t: Token | undefined): boolean {
  if (!t) return false;
  if (t.type === 'ident' || t.type === 'number' || t.type === 'string') return true;
  if (t.type === 'keyword') return t.upper === 'NULL' || t.upper === 'END';
  return isPunct(t, ')') || isPunct(t, '*');
}

function blockRefs(tokens: Token[], match: number[], block: Block): Ref[] {
  return parseRefs(tokens, match, block.start, block.end);
}

function afterExpressionKeywords(clause: string): string[] {
  switch (clause) {
    case 'SELECT': return ['FROM', 'AS'];
    case 'WHERE': return ['AND', 'OR', 'GROUP BY', 'ORDER BY', 'IN', 'LIKE', 'IS NULL', 'BETWEEN'];
    case 'ON': return ['AND', 'WHERE', 'JOIN', 'LEFT JOIN'];
    case 'GROUP': return ['HAVING', 'ORDER BY'];
    case 'ORDER': return ['ASC', 'DESC', 'LIMIT'];
    case 'HAVING': return ['AND', 'OR', 'ORDER BY'];
    default: return [];
  }
}

/**
 * 인덱스 `k` 자리 앞의 `컬럼 비교연산자` 또는 `컬럼 IN (…,`. 비교 대상 컬럼을 못 찾으면 null.
 */
function compareBefore(tokens: Token[], k: number): Compare | null {
  let j = k - 1;
  const inList = !isComparison(tokens[j]);
  if (!inList) {
    j -= 1;
  } else {
    // IN 목록 — 앞 원소들과 쉼표를 거슬러 여는 괄호까지.
    while (j >= 0 && (isPunct(tokens[j], ',') || tokens[j].type === 'string' || tokens[j].type === 'number')) j--;
    if (!isPunct(tokens[j], '(') || !isKeyword(tokens[j - 1], 'IN')) return null;
    j -= 2;
    if (isKeyword(tokens[j], 'NOT')) j--;
  }
  if (!isName(tokens[j])) return null;
  const column = tokens[j].value!;
  const owner = tokens[j - 2];
  const qualifier = isPunct(tokens[j - 1], '.') && isName(owner) ? owner.value : null;
  return { column, qualifier, inList };
}

/** 문서 전체에서 FROM·JOIN 이 가리키는 이름 — 입력이 멈췄을 때 컬럼을 미리 받아 두는 재료. */
export function referencedTables(text: string, options: TokenizeOptions = {}): { name: string; schema: string | null }[] {
  const tokens = tokenize(text, options).filter((t) => t.type !== 'comment');
  const match = matchParens(tokens);
  const names: { name: string; schema: string | null }[] = [];
  const seen = new Set<string>();
  const collect = (ref: Ref) => {
    if (ref.kind !== 'table') return;
    const key = `${ref.schema || ''}.${ref.name}`.toLowerCase();
    if (seen.has(key)) return;
    seen.add(key);
    names.push({ name: ref.name!, schema: ref.schema ?? null });
  };
  parseRefs(tokens, match, 0, tokens.length).forEach((r) => collect(r));
  // 괄호 속(서브쿼리·CTE)의 FROM 도 훑는다 — parseRefs 는 한 층만 본다.
  for (let k = 0; k < tokens.length; k++) {
    if (isPunct(tokens[k], '(') && (isKeyword(tokens[k + 1], 'SELECT') || isKeyword(tokens[k + 1], 'WITH'))) {
      parseRefs(tokens, match, k + 1, closeOf(match, k, tokens.length)).forEach((r) => collect(r));
    }
  }
  return names;
}
