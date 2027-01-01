// 작업 공간이 quvi-data 를 부르는 길 — agent 가 그 대화의 참가자인 지금 보는 사람의 신원으로, 정해 둔 도구만 부른다. 결과는 어디에도
// 남지 않는다(web_quvi 의 `/api/db-browse/*` 자리).

import { authFetch } from '../../auth/token';
import { ROLE } from './tool-roles';

const base = (id: string) => `/api/sessions/${encodeURIComponent(id)}/data`;

/** quvi-data 를 부르지 못했다 — `code` 가 `data.refused` 면 `message` 는 quvi-data 가 쓴 거절 그대로다. */
export class DataError extends Error {
  constructor(readonly code: string, message: string) {
    super(message);
  }
}

export type LookupTool = typeof ROLE.listTables | typeof ROLE.tableSchema | typeof ROLE.shapedColumns
  | typeof ROLE.codeMapping;

async function failure(res: Response): Promise<DataError> {
  const body = (await res.json().catch(() => ({}))) as { code?: string; message?: string };
  return new DataError(body.code ?? `http.${res.status}`, body.message ?? `HTTP ${res.status}`);
}

/**
 * 조회 도구 하나 — 답은 quvi-data 가 쓴 JSON 그대로다(봉투 `{success, data}` 가 있으면 그 `data`).
 *
 * @param params 배열은 같은 이름을 되풀이해 싣는다(`tables=a&tables=b`)
 * @param workflowId 이 조회가 선 답의 Workflow — 감사에 남는다
 */
export async function dataLookup(sessionId: string, tool: LookupTool,
  params: Record<string, string | number | string[] | undefined> = {}, workflowId?: string): Promise<unknown> {
  const q = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value === undefined) continue;
    if (Array.isArray(value)) value.forEach((v) => q.append(key, v));
    else q.append(key, String(value));
  }
  if (workflowId) q.append('workflowId', workflowId);
  const query = q.toString();
  const res = await authFetch(`${base(sessionId)}/${tool}${query ? `?${query}` : ''}`);
  if (!res.ok) throw await failure(res);
  const body = (await res.json()) as { result?: unknown };
  const result = body.result as { success?: boolean; data?: unknown } | undefined;
  return result && typeof result === 'object' && 'data' in result && result.success !== false ? result.data : result;
}

export interface SqlColumn {
  name: string;
  type?: string;
}

/** ExecuteSql 한 쪽 — `cursor` 가 있으면 행이 더 있고, 그 값만 실어 다시 부르면 다음 쪽이다(문장을 다시 돌린다). */
export interface SqlPage {
  columns: SqlColumn[];
  rows: unknown[][];
  offset?: number;
  rowCount?: number;
  cursor?: string;
}

/**
 * SELECT 를 지금 보는 사람으로 quvi-data 의 ExecuteSql 로 돌린다. 쓰기·정의는 돌지 않는다 — quvi-data 가 거절하거나 확인을 구해 거절로
 * 끝난다. `sql` 은 SQL 하한선 위 사람만 보낸다. `cursor` 는 앞 쪽의 다음이다.
 */
export async function runSql(sessionId: string, req: { sql: string } | { cursor: string },
  workflowId?: string): Promise<SqlPage> {
  const res = await authFetch(`${base(sessionId)}/${ROLE.executeSql}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ ...req, ...(workflowId ? { workflowId } : {}) }),
  });
  if (!res.ok) throw await failure(res);
  return (await res.json()) as SqlPage;
}

export interface ShapedRule {
  table: string;
  semanticTable: string;
  type: 'where' | 'column' | 'relation';
  description: string | null;
}

/** 권한 적용본과 그것을 그리는 화면 — `resourceUri` 는 quvi-data 가 그 도구의 결과 화면으로 밝힌 `ui://` 주소이고, 없으면 null 이다. */
export interface ShapedSqlOutcome {
  result: ShapedSqlResult;
  resourceUri: string | null;
}

/** 편집기 문장에 요청자의 Access Rule 까지 건 문장 — 규칙이 안 걸렸으면 `accessApplied` 가 거짓이다. */
export interface ShapedSqlResult {
  sql: string;
  accessApplied: boolean;
  placeholders: string[];
  rules: ShapedRule[];
}

/**
 * 편집기 문장을 실행할 때 DB 로 나갈 문장 — quvi-data 가 요청자의 Access Rule 까지 걸어 준다. 저장하지 않고 부를 때마다 새로 만든다.
 * 이 배포의 quvi-data 에 그 도구가 없으면 `data.notFound` 다.
 */
/** 화면 도구 요청 — 도구의 인자는 `arguments` 안에 간다(`web-agent.screen-request`). */
export function shapedSqlRequest(sql: string, workflowId?: string): { arguments: { sql: string }; workflowId?: string } {
  return { arguments: { sql }, ...(workflowId ? { workflowId } : {}) };
}

export async function shapedSql(sessionId: string, sql: string, workflowId?: string): Promise<ShapedSqlOutcome> {
  const res = await authFetch(`/api/sessions/${encodeURIComponent(sessionId)}/screen/${ROLE.shapedSql}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(shapedSqlRequest(sql, workflowId)),
  });
  if (!res.ok) throw await failure(res);
  const body = (await res.json()) as { result: ShapedSqlResult; resourceUri?: string };
  return { result: body.result, resourceUri: body.resourceUri ?? null };
}

/**
 * quvi-data 가 쓰기 전에 부른 사람에게 묻는 것(form elicitation) — `message`·`requestedSchema` 는 quvi-data 가 그 사람의 언어로 쓴
 * 그대로다. 스스로 묻는다고 등록되지 않은 서버면 quring 이 부르기 전에 같은 모양으로 묻는다. 답은 `token`·`state` 를 그대로 실어 같은 도구·인자로 보낸다(`web-agent.screen-answer-request`).
 */
export interface ScreenPending {
  id: string;
  message: string;
  requestedSchema: { properties?: Record<string, { type?: string; title?: string; enum?: string[]; default?: string }>; required?: string[] };
  state: string;
  token: string;
  expiresAt: number;
}

/** 화면 도구의 답 — 끝났으면 `result`, quvi-data 가 사람에게 물으면 `pending`(`web-agent.screen-result`). */
export interface ScreenOutcome<T = unknown> {
  result?: T;
  pending?: ScreenPending;
}

/** 글 인자는 비어 있으면 안 된다 — 비운 선택 글은 `undefined` 로 보낸다. 배열은 글 목록 하나다(조회 키들). */
export type ScreenArguments = Record<string, string | number | boolean | string[] | undefined>;

type ScreenValue = string | number | boolean | string[];

function screenArguments(args: ScreenArguments): Record<string, ScreenValue> {
  return Object.fromEntries(Object.entries(args).filter(([, v]) => v !== undefined)) as Record<string, ScreenValue>;
}

/** 화면 도구 하나를 지금 보는 사람으로 — 쓰는 도구면 `pending` 이 올 수 있다. 빈 인자(`undefined`)는 싣지 않는다. */
export async function screenCall<T>(sessionId: string, tool: string, args: ScreenArguments = {}, workflowId?: string):
  Promise<ScreenOutcome<T>> {
  const res = await authFetch(`/api/sessions/${encodeURIComponent(sessionId)}/screen/${tool}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ arguments: screenArguments(args), ...(workflowId ? { workflowId } : {}) }),
  });
  if (!res.ok) throw await failure(res);
  return (await res.json()) as ScreenOutcome<T>;
}

/** 사람이 그 물음에 한 답 — `accept` 면 `content` 는 물음의 칸만이다. */
export interface ScreenAnswer {
  action: 'accept' | 'decline' | 'cancel';
  content?: Record<string, string>;
}

/** 물음을 받은 그 사람의 답을 같은 호출에 실어 보낸다. 지난 물음은 `confirmation.expired`, 남의 물음은 `confirmation.notFound` 다. */
export async function screenAnswer<T>(sessionId: string, tool: string, args: ScreenArguments, pending: ScreenPending,
  answer: ScreenAnswer, workflowId?: string): Promise<ScreenOutcome<T>> {
  const res = await authFetch(`/api/sessions/${encodeURIComponent(sessionId)}/screen/${tool}/answer`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      arguments: screenArguments(args),
      ...(workflowId ? { workflowId } : {}),
      token: pending.token,
      state: pending.state,
      action: answer.action,
      ...(answer.action === 'accept' ? { content: answer.content ?? {} } : {}),
    }),
  });
  if (!res.ok) throw await failure(res);
  return (await res.json()) as ScreenOutcome<T>;
}

/** 화면 도구가 내준 파일 — 이름은 quvi-data 가 적은 그대로다(상한에서 잘린 파일은 이름 끝에 `_first<상한>`). */
export interface ScreenFile {
  blob: Blob;
  filename: string | null;
}

// `filename*=UTF-8''…` 이 있으면 그것, 없으면 `filename="…"` — agent 는 둘 다 싣는다.
function filenameOf(disposition: string | null): string | null {
  if (!disposition) return null;
  const encoded = /filename\*=UTF-8''([^;]+)/i.exec(disposition);
  if (encoded) {
    try {
      return decodeURIComponent(encoded[1].trim());
    } catch {
      // 풀지 못하면 아래의 평문 이름으로 간다
    }
  }
  const plain = /filename="?([^";]+)"?/i.exec(disposition);
  return plain ? plain[1] : null;
}

/**
 * 파일을 내는 화면 도구 하나를 지금 보는 사람으로 — quvi-data 가 낸 자원(`resource_link`)을 agent 가 같은 사람의 토큰으로 읽어 그대로
 * 흘린다(`POST /screen/{tool}/file`). 이 배포의 quvi-data 에 그 도구가 없으면 `data.notFound` 다. 빈 인자(`undefined`)는 싣지 않는다.
 */
export async function screenFile(sessionId: string, tool: string, args: Record<string, unknown>, workflowId?: string):
  Promise<ScreenFile> {
  const res = await authFetch(`/api/sessions/${encodeURIComponent(sessionId)}/screen/${tool}/file`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      arguments: Object.fromEntries(Object.entries(args).filter(([, v]) => v !== undefined)),
      ...(workflowId ? { workflowId } : {}),
    }),
  });
  if (!res.ok) throw await failure(res);
  return { blob: await res.blob(), filename: filenameOf(res.headers.get('Content-Disposition')) };
}
