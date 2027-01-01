import type { MessageReaction } from './chat/Reactions';
import { authFetch } from '../auth/token';
import type { AttachmentLimits } from './chat/attachments';
import type { CallToolResult } from '../host/session';
import { saveRead } from '../host/saveBlob';
import { toToolResult, type CallAnswer } from '../host/tools';
import { currentLang } from '../i18n';
import type { Effort, OfferedModels } from '../settings/api';
import { setQuietHours, type QuietHours } from '../personal/quietHours';
import { readSocket, SocketRefused, SocketUnavailable, socketWanted } from '../stream/socket';
import { eventOf, parseSse } from './sse';
import { saidHere, screenNow, unsaidHere, type Screen } from '../screen/situation';
import type { AnswerPart, AskOpened, Call, SessionCard, SubSession, FileItem, SessionDetail, SessionListEvent, SessionSummary, StreamEvent, TablePage, ToCheckRow, VoiceLine, VoiceTalkEntry } from './types';

const HEADERS = { 'Content-Type': 'application/json' };

/**
 * The agent answered, with a failure. `said` is the sentence it wrote for a person (`message` of its body), '' when the body
 * carried none — a front's HTML page or an empty body.
 */
export class ApiError extends Error {
  /** `code`: the agent's refusal code, '' when the body carried none. */
  constructor(readonly status: number, readonly said: string, readonly code = '') {
    super(said || `HTTP ${status}`);
  }
}

export async function failure(res: Response): Promise<ApiError> {
  const body = (await res.json().catch(() => ({}))) as { message?: unknown; error?: unknown; reason?: unknown; code?: unknown };
  // `reason` is the `{ok:false, reason}` refusal of the remote-directory routes.
  const said = typeof body.message === 'string' ? body.message : typeof body.error === 'string' ? body.error
    : typeof body.reason === 'string' ? body.reason : '';
  return new ApiError(res.status, said, typeof body.code === 'string' ? body.code : '');
}

async function post<T>(path: string, body: unknown): Promise<T> {
  const res = await authFetch(path, { method: 'POST', headers: HEADERS, body: JSON.stringify(body) });
  if (!res.ok) throw await failure(res);
  const text = await res.text();
  return (text === '' ? {} : JSON.parse(text)) as T;
}

const base = (id: string) => `/api/sessions/${encodeURIComponent(id)}`;

/**
 * 내 대화를 최근 것부터 한 쪽. `next` 가 있으면 그 값을 `cursor` 로 다음 쪽을 읽는다 — 거른 목록의 다음 쪽은 같은 `search` 로.
 * `search` 는 제목의 부분 일치(대소문자 무관). 인자 없이 부르면 첫 쪽의 줄만 돌려준다.
 */
export function listSessions(): Promise<SessionSummary[]>;
export function listSessions(query: { search?: string; cursor?: string; limit?: number }): Promise<{ items: SessionSummary[]; next?: string }>;
export async function listSessions(query?: { search?: string; cursor?: string; limit?: number }): Promise<SessionSummary[] | { items: SessionSummary[]; next?: string }> {
  const params = new URLSearchParams();
  if (query?.limit !== undefined) params.set('limit', String(query.limit));
  if (query?.search) params.set('search', query.search);
  if (query?.cursor) params.set('cursor', query.cursor);
  const qs = params.toString();
  const res = await authFetch(qs === '' ? '/api/sessions' : `/api/sessions?${qs}`);
  if (!res.ok) throw await failure(res);
  const body = (await res.json()) as { items?: SessionSummary[]; next?: string };
  const items = body.items ?? [];
  if (query === undefined) return items;
  return body.next ? { items, next: body.next } : { items };
}

/** 확인할 메시지 — 볼 것이 있는 내 세션을 새것부터, 통째로. 함께 오는 울리지 않는 시간은 `personal/quietHours` 에 둔다. */
export async function listToCheck(): Promise<ToCheckRow[]> {
  const res = await authFetch('/api/sessions/to-check');
  if (!res.ok) throw await failure(res);
  const body = (await res.json()) as { items?: ToCheckRow[]; quietHours?: QuietHours };
  setQuietHours(body.quietHours ?? null);
  return body.items ?? [];
}

/** 에이전트가 방금 나를 부른 것 가운데 아직 어느 화면도 맡지 않은 것. */
export async function listCalls(): Promise<Call[]> {
  const res = await authFetch('/api/sessions/calls');
  if (!res.ok) throw await failure(res);
  const body = (await res.json()) as { calls?: Call[] };
  return body.calls ?? [];
}

/**
 * 이 화면이 그 부름에 무엇을 할 수 있는지 알린다 — `watching`: 보고 있어 울릴 것이 없다, `rang`: 울리겠다, `off`: 울릴 길이 없다.
 *
 * @returns 이 화면이 울려야 하는가 — `rang` 을 보낸 화면 가운데 하나에만 true 다
 */
export async function settleCall(id: string, outcome: 'watching' | 'rang' | 'off'): Promise<boolean> {
  return (await post<{ ring?: unknown }>(`/api/sessions/calls/${encodeURIComponent(id)}`, { outcome })).ring === true;
}

/** 대화 목록이 바뀌었다(제목이 지어졌거나 바뀌었다) — 레일이 목록을 다시 읽는다. */
export const SESSIONS_CHANGED = 'quvi:sessions-changed';

export function announceSessionsChanged(): void {
  window.dispatchEvent(new Event(SESSIONS_CHANGED));
}

/**
 * 목록 스트림이 그 대화가 바뀌었다고 알렸다 — `detail` 은 `{ sessionId }`. 열린 대화 화면이 대화 밖에 사는 그 대화의 설정(원격
 * 디렉토리)을 다시 읽는다: 다른 탭·기기나 앱의 선택기가 바꾼 것.
 */
export const SESSION_CHANGED = 'quvi:session-changed';

/** 이 화면이 대화의 읽음을 올렸다 — `detail` 은 `{ sessionId, readAt }`. 레일이 그 줄의 점을 거둔다. */
export const SESSION_READ = 'quvi:session-read';

/**
 * 그 대화를 `at` 까지 읽었다고 서버에 남긴다 — 없으면 서버의 지금까지. 서버는 앞으로만 옮기고 제 시각보다 뒤는 제 시각으로 자른다.
 * 남은 값을 {@link SESSION_READ} 로 알린다. 내 대화가 아니면 404 다.
 */
export async function markSessionRead(id: string, at?: number): Promise<number> {
  const res = await post<{ readAt?: unknown }>(`${base(id)}/read`, at === undefined ? {} : { at });
  const readAt = typeof res.readAt === 'number' ? res.readAt : at ?? 0;
  window.dispatchEvent(new CustomEvent(SESSION_READ, { detail: { sessionId: id, readAt } }));
  return readAt;
}

/** 내 목록의 맨 위에 고정하거나 푼다 — 고정은 사람의 것이라 내 다른 화면에도 선다. */
export async function pinSession(id: string, pinned: boolean): Promise<boolean> {
  const res = await post<{ pinned?: unknown }>(`${base(id)}/${pinned ? 'pin' : 'unpin'}`, {});
  return typeof res.pinned === 'boolean' ? res.pinned : pinned;
}

/** 목록 스트림이 낸 JSON 이 목록 이벤트면 그것, 아니면(`ping`·모르는 type) null — SSE 의 `data:` 와 소켓의 `data` 가 같은 검사를 지난다. */
export function listEventOf(value: unknown): SessionListEvent | null {
  const e = (typeof value === 'object' && value !== null ? value : {}) as { type?: unknown; sessionId?: unknown; readAt?: unknown };
  if (e.type === 'session.changed') return { type: 'session.changed', sessionId: typeof e.sessionId === 'string' ? e.sessionId : undefined };
  if (e.type === 'session.read' && typeof e.sessionId === 'string' && typeof e.readAt === 'number') {
    return { type: 'session.read', sessionId: e.sessionId, readAt: e.readAt };
  }
  return null;
}

/** SSE 본문에서 목록 이벤트를 꺼낸다. 줄이 청크 경계에서 잘려도 `rest` 로 이어 받는다. `ping` 과 모르는 type 은 버린다. */
export function parseSessionListSse(buffer: string): { events: SessionListEvent[]; rest: string } {
  const events: SessionListEvent[] = [];
  const blocks = buffer.split(/\r\n\r\n|\n\n|\r\r/);
  const rest = blocks.pop() ?? '';
  for (const block of blocks) {
    const data = block
      .split(/\r\n|\n|\r/)
      .filter((line) => line.startsWith('data:'))
      .map((line) => line.slice(5).replace(/^ /, ''))
      .join('\n');
    if (data === '') continue;
    try {
      const event = listEventOf(JSON.parse(data));
      if (event) events.push(event);
    } catch {
      // 깨진 조각 하나가 스트림을 끊지 않는다.
    }
  }
  return { events, rest };
}

/**
 * 내 대화 목록 스트림을 연다. 받은 조각마다 `onBytes` 를 부른다(ping 포함 — 조용한 연결을 가려내는 데 쓴다). 연결이 끝나면
 * 그대로 돌아온다 — 다시 여는 것은 부르는 쪽이다. 중단은 `signal` 로.
 */
export async function readSessionListStream(
  onEvent: (event: SessionListEvent) => void,
  signal: AbortSignal,
  onOpen: () => void,
  onBytes: () => void,
): Promise<void> {
  if (await socketWanted()) {
    try {
      await readSocket({ stream: 'sessions' }, (frame) => {
        onBytes();
        const event = listEventOf(frame.data);
        if (event) onEvent(event);
      }, signal, onOpen);
      return;
    } catch (e) {
      if (e instanceof SocketRefused) throw new ApiError(e.status, e.message, e.code);
      if (!(e instanceof SocketUnavailable)) throw e;
    }
  }
  const res = await authFetch('/api/sessions/stream', { headers: { Accept: 'text/event-stream' }, signal });
  if (!res.ok || !res.body) throw new ApiError(res.status, '');
  onOpen();
  const reader = res.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  for (;;) {
    const { done, value } = await reader.read();
    if (done) return;
    onBytes();
    buffer += decoder.decode(value, { stream: true });
    const parsed = parseSessionListSse(buffer);
    buffer = parsed.rest;
    parsed.events.forEach(onEvent);
  }
}

/** 참가자면 누구나 바꾼다. 바꾼 제목은 첫 말이 덮지 않는다. */
export function renameSession(id: string, title: string): Promise<SessionDetail> {
  return post(base(id), { title });
}

/** 대화를 지운다 — 부른 사람이 대화에서 나간다(다른 참가자에게는 그대로이고, 마지막 사람이 나가면 숨는다). 파일은 지워지지 않는다. 이미 나간 대화는 404. 거절 사유는 서버의 말 그대로 던진다. */
export async function deleteSession(id: string): Promise<void> {
  const res = await authFetch(`${base(id)}/delete`, { method: 'POST', headers: HEADERS, body: '{}' });
  if (!res.ok) throw await failure(res);
}

export async function getSession(id: string): Promise<SessionDetail> {
  const res = await authFetch(base(id));
  if (!res.ok) throw await failure(res);
  return (await res.json()) as SessionDetail;
}

/** 내게 열린 모델(배포의 등록에서 내 Group 이 좁힌 뒤) — 목록이 없는 답은 빈 목록이라 모델 자리가 서지 않는다. */
export async function offeredModels(): Promise<OfferedModels> {
  const res = await authFetch('/api/llm/models');
  if (!res.ok) throw await failure(res);
  const body = (await res.json()) as Partial<OfferedModels>;
  return { ...body, models: Array.isArray(body.models) ? body.models : [] };
}

/**
 * `effort`·`model` 이 없으면 내 계정의 기본을 건다. `universeId` 가 없으면 내 기본 Universe 에 선다 — 있으면 내 Universe 가운데
 * 하나여야 하고, 아니면 대화가 열리지 않는다(PID-I30).
 */
/** 기본 채팅이 연 서브 세션 — 최근에 움직인 것부터. */
export async function listSubSessions(sessionId: string): Promise<SubSession[]> {
  const res = await authFetch(`/api/sessions/${encodeURIComponent(sessionId)}/sub-sessions`);
  if (!res.ok) throw await failure(res);
  const body = (await res.json()) as { items?: SubSession[] };
  return body.items ?? [];
}

async function listCards(sessionId: string, which: 'waiting-cards' | 'answered-cards'): Promise<SessionCard[]> {
  const res = await authFetch(`${base(sessionId)}/${which}`);
  if (!res.ok) throw await failure(res);
  const body = (await res.json()) as { items?: SessionCard[] };
  return body.items ?? [];
}

/** 이 대화의 입력창 위에 설 카드들 — 먼저 기다리기 시작한 것부터, 통째로. 기본 채팅이면 다른 대화의 것까지다. */
export const listWaitingCards = (sessionId: string) => listCards(sessionId, 'waiting-cards');

/** 이 기본 채팅에 섰다가 내가 답한 다른 대화의 카드들 — 먼저 답한 것부터. */
export const listAnsweredCards = (sessionId: string) => listCards(sessionId, 'answered-cards');

export function createSession(firstMessage?: string, effort?: Effort, model?: string, universeId?: number,
  orchestrator?: Orchestrator): Promise<{ id: string }> {
  return post('/api/sessions', {
    clientRequestId: crypto.randomUUID(),
    ...(firstMessage ? { firstMessage } : {}),
    ...(universeId !== undefined ? { universeId } : {}),
    ...(orchestrator ? { orchestrator } : {}),
    ...(model ? { model } : {}),
    ...(effort ? { effort } : {}),
  });
}

/**
 * 열린 대화의 모델과 생각 수준을 통째로 갈아 끼운다 — 빠진 쪽은 대화가 갖지 않게 된다(모델은 만든 사람의 기본이, 생각 수준은 모델의
 * 것이 답한다). 그래서 바꾸지 않는 쪽도 지금 값을 실어 보낸다. 대화를 만든 사람만, 답이 도는 동안은 거절된다.
 */
export function chooseModel(id: string, chosen: { model: string | null; effort: Effort | null }): Promise<unknown> {
  return post(`${base(id)}/model`, {
    ...(chosen.model ? { model: chosen.model } : {}),
    ...(chosen.effort ? { effort: chosen.effort } : {}),
  });
}

/** 열린 대화를 돌리는 것을 바꾼다 — 다음 턴부터 고른 것이 지금까지의 대화를 이어 받는다. 만든 사람만, 답이 도는 동안은 거절된다. */
export function chooseOrchestrator(id: string, orchestrator: Orchestrator): Promise<unknown> {
  return post(`${base(id)}/orchestrator`, { orchestrator });
}

/**
 * 진행 중인 턴이 있으면 `joined` — 다음 도구 경계에서 그 턴에 합류한다. 사람이 둘 이상인 대화에서 에이전트를 부르지 않은 말은
 * `posted` 라 턴이 없다. 말할 때 이 화면에 있던 것이 함께 간다 — 친 말도 보이스의 말도 이 길이다.
 *
 * @param more `appScreen`: 부른 쪽이 앱을 띄워 두고 이 턴의 `app` 요청(`CanvasLookEntry`)에 답한다. `spoken`: 보이스로 한 부탁과 함께 에이전트에게만
 *   가는 것. `edits`: 이 말이 고쳐 묻는, 걷어낸 말의 id — 보이스로 한 부탁이었으면 서버가 그때 함께 간 것을 다시 싣는다.
 *   `withoutPcNames`: 글과 `spoken` 에서 PC 의 이름을 뺀 것 — 이름을 막은 배포의 서버는 이것을 받고, 답의 `text` 로 받은 글을 말한다
 */
export function sendMessage(id: string, text: string, attachments: string[] = [],
  { appScreen, spoken, edits, withoutPcNames }: { appScreen?: boolean; spoken?: string; edits?: string; withoutPcNames?: { text: string; spoken: string } } = {},
): Promise<{ workflowId?: string; mode: 'started' | 'joined' | 'posted'; text?: string }> {
  const send = (screen: Screen) => post<{ workflowId?: string; mode: 'started' | 'joined' | 'posted'; text?: string }>(`${base(id)}/messages`, {
    text, clientRequestId: crypto.randomUUID(), ...(attachments.length > 0 ? { attachments } : {}), ...(appScreen ? { appScreen } : {}), screen,
    ...(spoken ? { spoken } : {}), ...(edits ? { edits } : {}), ...(withoutPcNames ? { withoutPcNames } : {}),
  });
  const screen = screenNow();
  return (screen instanceof Promise ? screen.then(send) : send(screen)).then((said) => {
    if (said.workflowId) saidHere(id, said.workflowId, said.text ?? text, said.mode === 'joined');
    return said;
  });
}

/**
 * 보이스와 나눈 말의 한 토막을 대화에 남긴다 — 말이 이어지는 동안 같은 `talkId` 로 지금까지의 글을 통째로 다시 보낸다.
 *
 * @param leaving 화면이 떠나는 중이다 — 떠난 뒤에도 요청이 간다. 브라우저는 그런 요청의 글을 64KB 까지만 받는다
 */
export async function keepVoiceTalk(id: string, talkId: string, lines: VoiceLine[], leaving = false, withoutPcNames?: VoiceLine[]): Promise<void> {
  const res = await authFetch(`${base(id)}/voice-talks/${talkId}`, { method: 'POST', headers: HEADERS, body: JSON.stringify({ lines, withoutPcNames }), keepalive: leaving });
  if (!res.ok) throw await failure(res);
}

/** {@link keepVoiceTalk} 로 남긴 토막을 남긴 사람이 다시 읽는다. */
export async function readVoiceTalk(id: string, talkId: string): Promise<VoiceLine[]> {
  const res = await authFetch(`${base(id)}/voice-talks/${talkId}`);
  if (!res.ok) throw await failure(res);
  return ((await res.json()) as VoiceTalkEntry).lines;
}

/**
 * 턴의 에이전트 메시지를 대화에 공유한다 — 그 턴을 일으킨 사람만. 한 방향이고, 이미 공유했으면 아무 일도 없다(`shared` 가 0).
 * 데이터 표를 낸 도구 호출은 표의 머리와 함께 공유되고, 다른 사람이 펼치면 그 사람의 권한으로 다시 읽힌다. 다른 도구 호출·결과는
 * 공유되지 않는다.
 */
export function shareWorkflow(id: string, workflowId: string): Promise<{ shared?: number }> {
  return post(`${base(id)}/workflows/${encodeURIComponent(workflowId)}/share`, {});
}

/**
 * 이 말부터 아래를 물린다 — 질문 고치기의 앞 절반이다. 고친 문장은 여느 말과 같은 길(`sendMessage`)로 가므로 여기 실리지 않는다.
 * 물린 자리에 도는 턴이 있으면 서버가 멈춘 뒤에 답한다.
 */
export async function retractFrom(id: string, entryId: string): Promise<{ messages?: number; workflows?: number }> {
  const res = await authFetch(`${base(id)}/messages/${encodeURIComponent(entryId)}/retract`, {
    method: 'POST', headers: HEADERS, body: '{}',
  });
  if (!res.ok) throw await failure(res);
  return (await res.json()) as { messages?: number; workflows?: number };
}

/** 표를 읽지 못했다 — `code` 가 `table.refused` 면 `message` 는 데이터 서버가 쓴 거절 그대로다. */
export class TableError extends Error {
  constructor(readonly code: string, message: string) {
    super(message);
  }
}

/**
 * 도구 호출이 낸 `n` 번째 표의 한 쪽을 지금 보는 사람의 권한으로 다시 읽는다 — 그 호출을 일으킨 사람이 받은 행이 아니다.
 */
export async function readTable(id: string, workflowId: string, nodeId: string, n: number, offset: number): Promise<TablePage> {
  const res = await authFetch(
    `${base(id)}/workflows/${encodeURIComponent(workflowId)}/nodes/${encodeURIComponent(nodeId)}/tables/${n}?offset=${offset}`,
  );
  if (!res.ok) {
    const body = (await res.json().catch(() => ({}))) as { code?: string; message?: string };
    throw new TableError(body.code ?? `http.${res.status}`, body.message ?? `HTTP ${res.status}`);
  }
  return (await res.json()) as TablePage;
}

/** 이 배포가 첨부(대화의 작업 공간)를 내는가 — 작업 공간이 없는 배포는 파일 도구도 없다. */
export async function attachmentsOffered(): Promise<boolean> {
  return (await composerOffers()).attachments;
}

/** 대화를 돌리는 것 — 자체 루프(`native`)와 컨테이너 벽 안의 Claude Code·Codex(AGH-C16). */
export type Orchestrator = 'native' | 'claude' | 'codex';

export interface ComposerOffers {
  /** 이 배포가 지금 세울 수 있는 오케스트레이터와 기본 — 서버가 말하지 않았으면 없다. 하나뿐이면 고를 것이 없다. */
  orchestrators?: { available: Orchestrator[]; default?: Orchestrator };
  attachments: boolean;
  /** 모델이 그림을 본다고 알려져 있다 — 모르면 false. */
  images: boolean;
  /** 이 사람에게 그림 첨부가 열렸다. 모델이 그림을 보지 못해도 파일로는 붙는다. */
  imageAttachments: boolean;
  /** 오케스트레이터마다 그림을 받는지 — 서버가 말한 것만 있다. */
  imagesBy?: Partial<Record<Orchestrator, boolean>>;
  /** 받아쓰기가 서면 한 녹음의 상한(초) — 배포가 두지 않았으면 Infinity. 서지 않으면 0. */
  dictationMaxSeconds: number;
  /** 듣고 말하는 음성 연결을 열 수 있다. */
  voice?: boolean;
  /** 첨부의 상한 — 서버가 말하지 않았으면 없다. */
  attachmentLimits?: AttachmentLimits;
  /** 대화 옆 Canvas 의 탭 수 상한 — 없으면 제한이 없다. */
  canvasMaxTabs?: number;
}

/** 서버의 답을 읽기 전, 또는 읽지 못했을 때. */
const NO_OFFERS: ComposerOffers = { attachments: false, images: false, imageAttachments: false, dictationMaxSeconds: 0 };

let lastOffers: ComposerOffers | undefined;

/**
 * 다시 읽기 전에 작성란이 세울 것 — 방금 본 화면의 것. 옮길 때마다 비우면 단추가 하나씩 튀어나온다. 그림과 오케스트레이터는 읽은 뒤에만
 * 선다: 그림은 Universe 마다 다르고, 오케스트레이터는 보낼 값을 정한다.
 */
export function offersBefore(): ComposerOffers {
  if (lastOffers === undefined) return NO_OFFERS;
  const { attachments, dictationMaxSeconds, attachmentLimits } = lastOffers;
  return { attachments, images: false, imageAttachments: false, dictationMaxSeconds, ...(attachmentLimits ? { attachmentLimits } : {}) };
}

/** 작성란이 내는 것 — 첨부·그림·받아쓰기. 못 읽으면 아무것도 내지 않는다. */
export async function composerOffers(universeId?: number): Promise<ComposerOffers> {
  // 그림 첨부의 하한선은 대화가 설 Universe 의 것이다 — 모르면 서버가 그 사람의 기본 Universe 로 답한다.
  const res = await authFetch(universeId === undefined ? '/api/capabilities' : `/api/capabilities?universeId=${universeId}`);
  if (!res.ok) return NO_OFFERS;
  lastOffers = offersOf(await res.json());
  return lastOffers;
}

/** `GET /api/capabilities` 의 답에서 작성란이 읽는 것 — 그림은 첨부(작업 공간)가 있을 때만이다. */
export function offersOf(body: {
  orchestrator?: { adapter?: string; available?: { adapter?: string; imageInput?: boolean }[] };
  features?: { attachments?: boolean; imageInput?: boolean; imageAttachments?: boolean; dictation?: { maxSeconds?: number }; voice?: boolean; attachmentLimits?: AttachmentLimits; canvasMaxTabs?: number };
}): ComposerOffers {
  const f = body.features ?? {};
  const available = (body.orchestrator?.available ?? []).map((a) => a.adapter).filter(isOrchestrator);
  const imagesBy: Partial<Record<Orchestrator, boolean>> = {};
  for (const a of body.orchestrator?.available ?? []) {
    if (isOrchestrator(a.adapter) && a.imageInput !== undefined) imagesBy[a.adapter] = f.attachments === true && a.imageInput;
  }
  return {
    ...(available.length > 0 ? { orchestrators: { available, default: isOrchestrator(body.orchestrator?.adapter) ? body.orchestrator?.adapter : undefined } } : {}),
    attachments: f.attachments === true,
    images: f.attachments === true && f.imageInput === true,
    imageAttachments: f.attachments === true && (f.imageAttachments ?? f.imageInput) === true,
    ...(Object.keys(imagesBy).length > 0 ? { imagesBy } : {}),
    dictationMaxSeconds: f.dictation ? Number(f.dictation.maxSeconds) || Infinity : 0,
    ...(f.voice === true ? { voice: true } : {}),
    ...(f.attachmentLimits ? { attachmentLimits: f.attachmentLimits } : {}),
    ...(f.canvasMaxTabs ? { canvasMaxTabs: f.canvasMaxTabs } : {}),
  };
}

/** 이 오케스트레이터가 돌리는 대화의 작성란이 그림을 받는가 — 업로드도 대화의 것으로 판정한다. 모르면 배포의 기본을 따른다. */
export function takesImages(offers: ComposerOffers, orchestrator?: Orchestrator): boolean {
  return (orchestrator && offers.imagesBy?.[orchestrator]) ?? offers.images;
}

export function isOrchestrator(name: unknown): name is Orchestrator {
  return name === 'native' || name === 'claude' || name === 'codex';
}

/**
 * 파일 하나를 대화의 작업 공간에 올린다 — 대화를 만든 사람만. 같은 이름이 있으면 `이름 (2).확장자` 로 비켜 두고, zip 은 풀린 파일도
 * 함께 돌려준다.
 */
export async function uploadFile(id: string, file: File, overwrite = false): Promise<FileItem[]> {
  const res = await authFetch(`${base(id)}/files?name=${encodeURIComponent(file.name)}${overwrite ? '&overwrite=true' : ''}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/octet-stream' },
    body: file,
  });
  if (!res.ok) throw await failure(res);
  const body = (await res.json()) as { items?: FileItem[] };
  return body.items ?? [];
}

/**
 * 앱 목록에서 고른 가져오기 파일(`.json`) 하나를 대화의 작업 공간 `outputs/` 에 올린다 — 첨부가 아니라서 첨부의 상한(CW-I21)을 거치지
 * 않는다. 놓인 파일 하나를 돌려주고, 그 이름이 `ImportApp` 에 주는 이름이다.
 */
export async function uploadAppFile(id: string, file: File): Promise<FileItem[]> {
  const res = await authFetch(`${base(id)}/files/app?name=${encodeURIComponent(file.name)}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/octet-stream' },
    body: file,
  });
  if (!res.ok) throw await failure(res);
  const body = (await res.json()) as { items?: FileItem[] };
  return body.items ?? [];
}

/**
 * 사람이 고친 파일을 저장한다. `version` 은 읽은 판이고, 그 사이 바뀌었으면 409 `file.changed` 다. 첨부는 그대로 남고 고친 것이 `outputs/` 에
 * 새로 놓인다 — 놓인 이름을 돌려준다.
 */
export async function saveEditedFile(id: string, name: string, version: string, body: string): Promise<{ name: string; version: string }> {
  const res = await authFetch(`${base(id)}/files/edited?name=${encodeURIComponent(name)}&version=${encodeURIComponent(version)}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/octet-stream' },
    body,
  });
  if (!res.ok) throw await failure(res);
  const saved = (await res.json()) as { items?: FileItem[] };
  return { name: saved.items?.[0]?.name ?? name, version: res.headers.get('X-Quring-File-Version') ?? '' };
}

/** 대화의 작업 공간에 있는 파일 — 다시 연 대화의 첨부 칩을 되살리는 데 쓴다. 대화를 만든 사람만 읽는다. */
export async function listFiles(id: string): Promise<FileItem[]> {
  const res = await authFetch(`${base(id)}/files`);
  if (!res.ok) throw await failure(res);
  const body = (await res.json()) as { items?: FileItem[] };
  return body.items ?? [];
}

/** 올린 파일 하나를 대화에서 뺀다 — 첨부 칩을 내리는 일이다. 파일이 지워지므로 개수와 합계에서도 빠진다. */
export async function removeUpload(id: string, name: string): Promise<FileItem[]> {
  const res = await authFetch(`${base(id)}/files/delete?name=${encodeURIComponent(name)}`, { method: 'POST' });
  if (!res.ok) throw await failure(res);
  const body = (await res.json()) as { items?: FileItem[] };
  return body.items ?? [];
}

export const fileAddress = (id: string, name: string) => `${base(id)}/files/content?name=${encodeURIComponent(name)}`;
/** 작업 공간의 파일 그대로 — 대화를 만든 사람이 아니면 서버가 거절한다. */
export const readFile = (id: string, name: string): Promise<Response> => authFetch(fileAddress(id, name));

/** 작업 공간의 문서를 화면이 그릴 모양으로 — PDF 이거나 JSON(`document/document.ts`). */
export const readPreview = (id: string, name: string, range?: string): Promise<Response> =>
  authFetch(`${base(id)}/files/preview?name=${encodeURIComponent(name)}`, range === undefined ? {} : { headers: { Range: range } });

/** 작업 공간의 파일을 내려받는다 — 접근 토큰이 머리에 실려야 해서 링크가 아니라 받아서 저장한다. */
export async function downloadFile(id: string, name: string): Promise<void> {
  await saveRead(name.split('/').pop() ?? name, async () => {
    const res = await readFile(id, name);
    if (!res.ok) throw await failure(res);
    return res.blob();
  });
}

/** Canvas 페이지를 읽지 못했다 — `status` 가 403·404 면 이 사람이 읽을 수 없는 페이지다. */
export class CanvasError extends Error {
  constructor(readonly status: number) {
    super(`HTTP ${status}`);
  }
}

/** 작업 공간의 페이지를 Canvas 에 그릴 한 장의 HTML 로 읽는다 — 보는 사람의 권한으로. */
export async function readCanvas(id: string, name: string): Promise<string> {
  const res = await authFetch(`${base(id)}/canvas?name=${encodeURIComponent(name)}`);
  if (!res.ok) throw new CanvasError(res.status);
  return res.text();
}

/** 첨부한 페이지를 곁의 그림·스타일까지 든 한 장으로 읽는다. `leftOut` 은 너무 커서 싣지 못한 파일의 수. */
export async function readAttachedPage(id: string, name: string): Promise<{ html: string; leftOut: number }> {
  const res = await authFetch(`${base(id)}/files/page?name=${encodeURIComponent(name)}&lang=${currentLang()}`);
  if (!res.ok) throw await failure(res);
  return { html: await res.text(), leftOut: Number(res.headers.get('X-Quring-Left-Out') ?? 0) };
}

/**
 * 손질한 Canvas 문서를 frame 이 열 주소로 바꾼다 — srcdoc 으로 그리면 셸의 정책(script-src 'self')을 물려받아 페이지의 script 가 돌지
 * 않는다. 문서를 맡는 것은 그 대화를 만든 사람뿐이고, 받은 주소는 1 분 안에 한 번만 열린다.
 */
export async function handCanvasFrame(id: string, html: string): Promise<string> {
  const res = await authFetch(`${base(id)}/canvas-frames`, {
    method: 'POST', headers: { 'Content-Type': 'text/html;charset=UTF-8' }, body: html,
  });
  if (!res.ok) throw new CanvasError(res.status);
  const body = (await res.json()) as { path?: unknown };
  if (typeof body.path !== 'string') throw new CanvasError(res.status);
  return body.path;
}

/** Canvas 에 열린 초안의 페이지가 부른 읽기 하나 — 무엇을 부를 수 있는지는 agent 가 정한다(계약 `web-agent.canvas-tool-call`). */
export async function callFromCanvas(id: string, name: string, args: Record<string, unknown>): Promise<CallToolResult> {
  return toToolResult(await post<CallAnswer>(`${base(id)}/canvas/tool-calls`, { name, arguments: args }));
}

/** Canvas 의 저장 단추가 부르는 저장 — 에이전트의 SaveAsApp 과 같은 저장이다(계약 `web-agent.canvas-app`). */
export interface CanvasApp {
  id: string;
  name: string;
  created: boolean;
  visibility: string;
  address: string;
  /** 앱은 저장됐으나 요청한 범위로 열지 못한 까닭. */
  shareRefused?: string;
  /** 다른 사람도 읽는 앱이 부르는 Data Endpoint — 앱의 공유가 이것을 열지는 않는다. */
  dataEndpoints?: string[];
}

/** `sharedWithGroups`: Group ids as the decimal text the server gave them — never a number. */
export function saveCanvasApp(sessionId: string, body: { page: string; id: string; name: string; visibility?: string; sharedWithGroups?: string[] }): Promise<CanvasApp> {
  return post<CanvasApp>(`${base(sessionId)}/canvas/app`, body);
}

/** 질문 카드의 답 — 답 글 하나(`answer`)와, 카드가 그린 질문마다 고른 것·쓴 말(`answers`). */
export function answerQuestion(id: string, questionId: string, answer: string, answers?: AnswerPart[]): Promise<unknown> {
  return post(`${base(id)}/answers`, answers ? { questionId, answer, answers } : { questionId, answer });
}

/** 다른 사람의 에이전트가 물은 것이 내가 정할 일이 아니라고 한다 — 다음 사람에게 넘어간다. */
export function passQuestion(id: string, questionId: string): Promise<unknown> {
  return post(`${base(id)}/answers`, { questionId, answer: '', passes: true });
}

/** 결정을 묻는 카드를 연다 — 서버가 나에게 묻는 것이 온다. 아직 아무것도 정하지 않는다. */
export function openAsk(id: string, questionId: string): Promise<AskOpened> {
  return post<AskOpened>(`${base(id)}/asks/open`, { questionId });
}

/** {@link openAsk} 의 카드에서 누른 것 — `token`·`state` 는 받은 그대로다. */
export function decideAsk(id: string, questionId: string, opened: AskOpened, decision: 'approve' | 'reject',
  content?: Record<string, string | number | boolean>): Promise<AskOpened> {
  return post<AskOpened>(`${base(id)}/asks/decide`, { questionId, token: opened.token, state: opened.state, decision, ...(content && { content }) });
}

/**
 * 쓰기 확인에 답한다 — 승인하면 그 쓰기가 실행되고, 거절하면 에이전트는 거절을 도구 결과로 받는다. `secrets` 는 카드의 비밀 칸에 사람이
 * 쳐 넣은 값이다 — 이 요청 본문으로만 가고, 모델 대화·스트림·기록 어디에도 실리지 않는다. `content` 는 카드의 form 칸에 채운 값이다.
 * `text` 는 메시지 카드의 본문을 사람이 고쳤을 때의 글이다.
 */
export async function decide(id: string, confirmationId: string, decision: 'approve' | 'reject', secrets?: Record<string, string>,
  content?: Record<string, string | number | boolean>, text?: string): Promise<IssuedValue[]> {
  const body: Record<string, unknown> = { confirmationId, decision };
  if (secrets && Object.keys(secrets).length > 0) body.secrets = secrets;
  if (content && Object.keys(content).length > 0) body.content = content;
  if (text !== undefined) body.text = text;
  const answer = await post<{ issued?: IssuedValue[] }>(`${base(id)}/decisions`, body);
  return answer.issued ?? [];
}

const cardPicturePath = (id: string, confirmationId: string, field: string) =>
  `${base(id)}/confirmations/${encodeURIComponent(confirmationId)}/pictures/${encodeURIComponent(field)}`;

/** 카드가 새 그림으로 내건 것 — 이 사람의 카드가 아니거나 더 기다리지 않으면 null. */
export async function readCardPicture(id: string, confirmationId: string, field: string): Promise<Blob | null> {
  const res = await authFetch(cardPicturePath(id, confirmationId, field));
  if (res.status === 404) return null;
  if (!res.ok) throw await failure(res);
  return res.blob();
}

/** 사람이 카드에 올린 그림 — 돌아온 값을 결정의 `content` 에 그 칸의 값으로 싣는다. */
export async function putCardPicture(id: string, confirmationId: string, field: string, file: File): Promise<string> {
  const res = await authFetch(`${cardPicturePath(id, confirmationId, field)}?name=${encodeURIComponent(file.name)}`, {
    method: 'POST', headers: { 'Content-Type': 'application/octet-stream' }, body: file,
  });
  if (!res.ok) throw await failure(res);
  return ((await res.json()) as { value: string }).value;
}

/** A value the confirmed write made (a password, a code) — shown to the person once, never kept. */
export interface IssuedValue {
  name: string;
  value: string;
}

/**
 * 도는 답에 보탰고 에이전트가 아직 받지 않은 말을 거둔다. `false` 면 이미 받은 말이라 대화에 선다 — 거뒀는지는 이 답만 안다.
 *
 * @param text `words.waiting` 이 말한 그대로
 */
export async function withdrawWords(id: string, text: string): Promise<boolean> {
  const { withdrawn } = await post<{ withdrawn?: boolean }>(`${base(id)}/words/withdraw`, { text });
  if (withdrawn === true) unsaidHere(id, text);
  return withdrawn === true;
}

/** 턴이 끝난 뒤에도 도는 작업 하나. 돌리는 쪽이 말한 것만 있다 — `id`·`kind` 밖은 모두 없을 수 있다. */
export interface BackgroundTask {
  id: string;
  kind: string;
  title?: string;
  agent?: string;
  workflow?: string;
  startedAt?: number;
  tokens?: number;
  toolCalls?: number;
  lastTool?: string;
  summary?: string;
  /** 서브에이전트가 받은 말이나 명령의 글. */
  detail?: string;
}

/** `unlisted`: 돌지만 무엇인지 말하지 못하고 하나씩 멈추지도 못하는 작업의 수. */
export interface BackgroundWork {
  tasks: BackgroundTask[];
  unlisted?: number;
}

export async function getBackgroundWork(id: string): Promise<BackgroundWork> {
  const res = await authFetch(`${base(id)}/background`);
  if (!res.ok) throw await failure(res);
  const work = (await res.json()) as Partial<BackgroundWork>;
  // An answer that is not a list is a failure, not "nothing runs".
  if (!Array.isArray(work.tasks)) throw new Error('not a background task list');
  return work as BackgroundWork;
}

/** `failed` 는 끝냈는지 알 수 없는 것, `notRunning` 은 이미 돌지 않던 것이다. */
export function stopBackgroundWork(id: string, taskIds: string[]): Promise<{ stopped: string[]; notRunning: string[]; failed: string[] }> {
  return post(`${base(id)}/background/stop`, { taskIds });
}

/**
 * 기다리는 내 말을 도는 답이 지금 받게 한다 — 도는 일을 백그라운드로 옮길 수 있으면 같은 턴이, 아니면 답을 끊고 다음 턴이 받는다.
 * false 면 기다리는 말이 없었고 도는 답은 그대로다.
 */
export async function sendWaitingNow(id: string): Promise<boolean> {
  return (await post<{ sent?: boolean }>(`${base(id)}/words/send-now`, {})).sent === true;
}

/** 턴 전체를 멈춘다 — 도는 도구도 같이 놓는다. 기다리던 말은 다음 턴을 연다. 대화는 남는다. */
export function interruptWorkflow(id: string): Promise<unknown> {
  return post(`${base(id)}/interrupt`, {});
}

/** 도는 도구 호출 하나만 끊는다 — 턴은 이어진다. */
export function stopTool(id: string, nodeId: string): Promise<unknown> {
  return post(`${base(id)}/nodes/${encodeURIComponent(nodeId)}/stop`, {});
}

/**
 * 대화 스트림을 열어 이벤트를 넘긴다 — WebSocket 으로 열 수 있으면 그것으로, 아니면 SSE 로. `afterSeq` 가 있으면 그 뒤부터 받는다(SSE 는
 * `Last-Event-ID`).
 * 처음부터 받을 때 `turns` 를 주면 최근 그만큼의 턴만 오고, 남은 앞이 있으면 `history.earlier` 가 먼저 온다 — 앞은 {@link earlierEvents} 로 읽는다.
 * 연결이 끝나면(정상 종료 포함) 그대로 돌아온다 — 다시 여는 것은 부르는 쪽이다. 중단은 `signal` 로.
 */
export async function readStream(
  id: string,
  afterSeq: number,
  onEvent: (event: StreamEvent) => void,
  signal: AbortSignal,
  onOpen?: () => void,
  turns?: number,
): Promise<void> {
  const recent = afterSeq > 0 ? undefined : turns;
  if (await socketWanted()) {
    try {
      await readSocket({ stream: 'session', sessionId: id, after: afterSeq, ...(recent === undefined ? {} : { turns: recent }) }, (frame) => {
        const event = eventOf(frame.data);
        if (event) onEvent(event);
      }, signal, () => onOpen?.());
      return;
    } catch (e) {
      if (e instanceof SocketRefused) throw new ApiError(e.status, e.message, e.code);
      if (!(e instanceof SocketUnavailable)) throw e;
    }
  }
  const headers: Record<string, string> = { Accept: 'text/event-stream' };
  if (afterSeq > 0) headers['Last-Event-ID'] = String(afterSeq);
  if (recent !== undefined) headers['Quring-Recent-Turns'] = String(recent);
  const res = await authFetch(`${base(id)}/stream`, { headers, signal });
  if (!res.ok || !res.body) throw new ApiError(res.status, '');
  onOpen?.();
  const reader = res.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  for (;;) {
    const { done, value } = await reader.read();
    if (done) return;
    buffer += decoder.decode(value, { stream: true });
    const parsed = parseSse(buffer);
    buffer = parsed.rest;
    parsed.events.forEach(onEvent);
  }
}

/** 스트림이 남긴 앞의 한 쪽 — `upTo` 까지의 마지막 `turns` 턴. `earlier` 는 그 앞 쪽의 `upTo` 이고 처음까지 왔으면 없다. */
export async function earlierEvents(id: string, upTo: number, turns: number, signal: AbortSignal): Promise<{ events: StreamEvent[]; earlier?: number }> {
  const res = await authFetch(`${base(id)}/events?upTo=${upTo}&turns=${turns}`, { signal });
  if (!res.ok) throw await failure(res);
  const body = (await res.json()) as { events?: unknown[]; earlier?: number };
  return { events: (body.events ?? []).map(eventOf).filter((e) => e !== null), earlier: body.earlier };
}

/** What a person may pick for a conversation's sandbox: names and what they are for, never an image or a variable. */
export interface SandboxChoices {
  profiles: { name: string; description?: string }[];
  /** The profile this conversation picked — absent when it uses the deployment's own image. */
  chosen?: string;
}

/** Fails (404/409) where the conversation is not the person's or the deployment runs no sandbox container. */
export async function getSandbox(id: string): Promise<SandboxChoices> {
  const res = await authFetch(`${base(id)}/sandbox`);
  if (!res.ok) throw await failure(res);
  return (await res.json()) as SandboxChoices;
}

/** A null name goes back to the deployment's own image. The container changes at the next call; the files stay. */
export function chooseSandbox(id: string, name: string | null): Promise<SandboxChoices> {
  return post(`${base(id)}/sandbox`, name ? { name } : {});
}

/** A remote server attached to the conversation. `unusableReason` is null while it can be used. */
export interface RemoteDir {
  alias: string;
  host: string;
  /** `customer` · `fleet` · `unknown` (the host is no longer offered). */
  kind: string;
  dir: string;
  tier?: number | null;
  account?: string | null;
  unusableReason?: string | null;
}

/** What a card that opens the desktop app's picker reads: the conversation's remote servers as they are now. */
export async function getRemoteDirs(id: string): Promise<RemoteDir[]> {
  const res = await authFetch(`${base(id)}/remote-dirs`);
  if (!res.ok) throw await failure(res);
  // An answer that is not a list (an older agent, a front's page) is a failure, not an empty list.
  const { dirs } = (await res.json()) as { dirs?: unknown };
  if (!Array.isArray(dirs)) throw new Error('not a remote server list');
  return dirs as RemoteDir[];
}

export interface SessionReactResponse {
  ok: boolean;
  reactions: MessageReaction[];
  readSessions: string[];
}

export async function reactSessionMessage(
  sessionId: string,
  entryId: string,
  emoji: string,
  add?: boolean,
): Promise<SessionReactResponse> {
  const res = await authFetch(`${base(sessionId)}/messages/${encodeURIComponent(entryId)}/reactions`, {
    method: 'POST',
    headers: HEADERS,
    body: JSON.stringify(add === undefined ? { emoji } : { emoji, add }),
  });
  if (!res.ok) throw await failure(res);
  return (await res.json()) as SessionReactResponse;
}
