import { sameWords } from './chat/personTags';
import type { SessionPhase, Entry, NoticeEntry, QuestionEntry, StreamEvent, TaskEntry, ToolCallEntry, ToolStep, UserMessageEntry } from './types';

export interface Row {
  /** entry.id 가 없는 모르는 종류는 도착 순번으로 구분한다. */
  key: string;
  workflowId: string;
  entry: Entry;
}

/** 마지막 `tool.progress`. `receivedAt` 은 이 브라우저의 시계 — 서버 시계와 어긋나도 "몇 초 전"이 맞게 한다. */
export interface ToolSignal {
  elapsedMs: number;
  receivedAt: number;
}

export interface SessionState {
  lastSeq: number;
  phase: SessionPhase;
  title?: string;
  /** 도는 턴. 없으면 null. */
  workflowId: string | null;
  entries: Row[];
  signals: Record<string, ToolSignal>;
  /**
   * 맡긴 질문(`AskData`) 호출마다 데이터 에이전트가 지난 단계 — 마지막 `tool.progress` 의 것이다. `signals` 와 달리 호출이 끝나도 턴이
   * 끝나도 남는다: 끝난 호출의 줄을 누르면 지난 단계를 다시 본다(web_quvi 의 `tool.steps`).
   */
  steps: Record<string, ToolStep[]>;
  context?: { used?: number; window?: number };
  /** `session.updated` 를 받을 때마다 오른다 — 참가자가 바뀌었을 수 있어 화면이 목록을 다시 읽는다. */
  updates: number;
  /** 에이전트가 아직 받지 않은 내 말, 보낸 차례대로 — 서버가 아는 것이라 다시 열거나 다른 기기에서 열어도 같다. */
  waiting: string[];
  /** `waiting` 과 같은 차례로, 그 말과 함께 보낸 파일 이름. */
  waitingFiles: string[][];
  /** `waiting` 가운데 보이스로 한 부탁. */
  spoken: string[];
  /** `waiting` 의 말을 거둘 수 있는가 — 대화를 돌리는 것에 따라 다르다. */
  withdrawable: boolean;
  /**
   * 대기 목록에서는 빠졌지만 아직 줄로 오지 않은 말 — 다음 턴이 이어 받거나 여러 말을 한꺼번에 받는 사이다. 화면은 줄이 설 때까지 그대로
   * 세워 둔다.
   */
  handing?: string[];
  /** `handing` 과 같은 차례로, 그 말과 함께 보낸 파일 이름. */
  handingFiles?: string[][];
  /** 지금의 대기 목록을 받은 뒤에 기다리던 말이 줄로 섰다 — 다음 목록에서 함께 빠진 말도 받은 것이다. */
  landed?: boolean;
  /** 질문을 고쳐 물린 턴 — 그 뒤에 늦게 오는 그 턴의 항목도 물러난 것이다(멈춘 턴의 마지막 말 같은 것). */
  retractedWorkflows?: string[];
  /** 소식이 열고 전할 말 없이 끝난 턴 — 서버가 알린 것만. 답이 비어 보이는 다른 까닭(실패·끊김)은 여기 들지 않는다. */
  quietWorkflows: ReadonlySet<string>;
  /** 마지막으로 끝난 턴이 끝까지 돌았으면 그 턴 — 실패했거나 멈췄거나 말없이 끝났으면 없고, 다음 턴이 시작하면 비운다. */
  finishedWorkflow?: string;
  /** 아직 받지 않은 앞이 여기까지 있다 — 최근 턴부터 연 긴 대화에서. 다 받았으면 없다. */
  earlier?: number;
  /** 아직 받지 않은 앞의 말을 물린 자리 — 그 말이 오면 접는다. `above` 는 물리기보다 앞선 줄의 key 다: 그 뒤에 온 말은 접지 않는다. */
  missedRetractions?: { entryId: string; workflowIds: string[]; above: ReadonlySet<string> }[];
}

export const emptySession: SessionState = {
  updates: 0,
  lastSeq: 0,
  phase: 'idle',
  workflowId: null,
  entries: [],
  signals: {},
  steps: {},
  quietWorkflows: new Set(),
  waiting: [],
  waitingFiles: [],
  spoken: [],
  withdrawable: false,
};

/** 이벤트 하나를 상태에 접는다. 이미 본 `seq` 와 모르는 `type` 은 상태를 바꾸지 않는다(재생이 겹쳐도 안전). */
export function applyEvent(state: SessionState, event: StreamEvent, now: number): SessionState {
  // 번호가 재생할 자리가 아니라 앞 사건의 것이다 — 늘 지금의 목록 전체다.
  if (event.type === 'words.waiting') {
    const waiting = event.texts ?? [];
    const taken = state.landed ? leftOver(state.waiting, waiting) : [];
    return { ...state, waiting, waitingFiles: waiting.map((_, i) => event.attachments?.[i] ?? []), spoken: event.spoken ?? [],
      withdrawable: event.withdrawable === true, landed: undefined,
      ...(taken.length > 0 ? { handing: [...(state.handing ?? []), ...taken.map((i) => state.waiting[i])],
        handingFiles: [...(state.handingFiles ?? []), ...taken.map((i) => state.waitingFiles[i] ?? [])] } : {}) };
  }
  if (event.seq <= state.lastSeq) return state;
  const next = { ...state, lastSeq: event.seq };
  switch (event.type) {
    case 'session.updated':
      return { ...next, phase: event.state ?? state.phase, title: event.title ?? state.title, updates: state.updates + 1 };
    case 'workflow.started':
      return { ...next, workflowId: event.workflowId ?? null, finishedWorkflow: undefined };
    case 'workflow.completed': {
      // 끝까지 돌았거나 멈춘 턴이 못 받은 말은 다음 턴이 이어 받는다. 실패한 턴은 그 전에 줄로 남긴다.
      const handing = (event.status === 'completed' || event.status === 'interrupted') && state.waiting.length > 0 ? state.waiting : undefined;
      const ended = { ...next, workflowId: null, signals: {}, handing, handingFiles: handing && state.waitingFiles, landed: undefined,
        finishedWorkflow: event.status === 'completed' && event.quiet !== true ? event.workflowId : undefined };
      if (event.quiet === true && event.workflowId !== undefined) ended.quietWorkflows = new Set([...state.quietWorkflows, event.workflowId]);
      // 끊긴 턴과 멈춘 턴은 그 자리에 한 줄을 남긴다 — 새로 고치지 않아도 "도는 중"으로 남지 않고, 다시 열어도 반쪽 답이 다 온 답으로 읽히지 않는다.
      return event.status === 'interrupted'
        ? putEntry(ended, event.workflowId ?? '', isCutOff(event) ? cutOffNotice(event) : stoppedNotice(event)) : ended;
    }
    case 'message.started':
    case 'message.completed':
      return event.message ? putEntry(taking(next, event.message), event.workflowId ?? '', event.message) : next;
    case 'node.started':
    case 'node.completed':
      return event.node ? putEntry(taking(next, event.node), event.workflowId ?? '', event.node) : next;
    case 'history.earlier':
      return { ...next, earlier: event.seq };
    case 'messages.retracted': {
      if (event.entryId === undefined) return next;
      const cut = { entryId: event.entryId, workflowIds: event.workflowIds ?? [], above: new Set(next.entries.map((e) => e.key)) };
      const here = next.earlier === undefined || next.entries.some((e) => e.entry.id === cut.entryId);
      return retractFrom(here ? next : { ...next, missedRetractions: [...(next.missedRetractions ?? []), cut] }, cut.entryId, cut.workflowIds);
    }
    case 'message.delta':
      return appendDelta(next, event.messageId, event.text ?? '');
    case 'tool.progress':
      return event.nodeId
        ? {
          ...next,
          signals: { ...state.signals, [event.nodeId]: { elapsedMs: event.elapsedMs ?? 0, receivedAt: now } },
          // 단계를 싣지 않은 신호는 지난 단계를 지우지 않는다.
          steps: Array.isArray(event.steps) ? { ...state.steps, [event.nodeId]: event.steps } : state.steps,
        }
        : next;
    case 'usage':
      return { ...next, context: event.context };
    default:
      return next;
  }
}

/**
 * 받지 않았던 앞의 한 쪽을 앞에 잇는다. 같은 항목이 뒤에도 있으면(그 사이 끝났거나 공유됐다) 앞의 자리에 뒤의 모양으로 선다.
 *
 * @param earlier 그보다 앞이 남았으면 그 번호
 */
export function prependEarlier(state: SessionState, events: StreamEvent[], earlier: number | undefined, now: number): SessionState {
  const page = events.reduce((s, event) => applyEvent(s, event, now), emptySession);
  const newer = positionsOf(state.entries);
  const moved = new Set<Row>();
  const before = page.entries.map((row) => {
    if (row.entry.id === undefined) return { ...row, key: `before-${state.earlier}-${row.key}` };
    const at = newer.get(row.entry.id);
    if (at === undefined) return row;
    const later = state.entries[at];
    moved.add(later);
    return later.entry.type === 'dataResponse' && later.workflowId !== row.workflowId ? row : { ...row, entry: later.entry };
  });
  // 이어 받은 앞은 모두 물리기보다 앞선 것이다.
  const cuts = (state.missedRetractions ?? []).map((cut) => ({ ...cut, above: new Set([...cut.above, ...before.map((row) => row.key)]) }));
  const joined: SessionState = {
    ...state,
    entries: [...before, ...(moved.size === 0 ? state.entries : state.entries.filter((row) => !moved.has(row)))],
    steps: { ...page.steps, ...state.steps },
    retractedWorkflows: [...new Set([...(page.retractedWorkflows ?? []), ...(state.retractedWorkflows ?? [])])],
    quietWorkflows: page.quietWorkflows.size === 0 ? state.quietWorkflows : new Set([...page.quietWorkflows, ...state.quietWorkflows]),
    earlier,
    missedRetractions: earlier === undefined || cuts.length === 0 ? undefined : cuts,
  };
  return cuts.reduce((s, cut) => retractFrom(s, cut.entryId, cut.workflowIds, cut.above), joined);
}

/** 끊긴 턴의 끝 — 청소가 소유 프로세스를 잃은 턴을, 재기동이 이전 boot 의 턴을 이렇게 끝낸다. */
export const CUT_OFF_CODES = ['workflow.owner_lost', 'workflow.restarted'];

function isCutOff(event: StreamEvent): boolean {
  return event.status === 'interrupted' && event.error !== undefined && CUT_OFF_CODES.includes(event.error.code);
}

function cutOffNotice(event: StreamEvent): Entry {
  return { type: 'notice', id: `cut-off-${event.workflowId ?? event.seq}`, level: 'warn', code: event.error?.code,
    text: event.error?.message ?? '' };
}

const STOPPED_CODE = 'workflow.stopped';

function stoppedNotice(event: StreamEvent): Entry {
  return { type: 'notice', id: `stopped-${event.workflowId ?? event.seq}`, level: 'info', code: STOPPED_CODE, text: '' };
}

/** 멈춘 턴의 끝에 이 화면이 세운 줄인가 — 서버가 보낸 항목이 아니다. */
export function isStopMark(row: Row): boolean {
  return row.entry.type === 'notice' && (row.entry as NoticeEntry).code === STOPPED_CODE;
}

/** 마지막 줄이 끊긴 턴의 안내이고 지금 도는 턴이 없으면 그 안내 — 그 아래 「이어서 하기」가 선다. */
export function latestCutOff(entries: Row[], running: boolean): NoticeEntry | null {
  if (running) return null;
  for (let i = entries.length - 1; i >= 0; i--) {
    const entry = entries[i].entry;
    if (entry.type === 'followUps' || entry.type === 'canvasLook') continue;
    return entry.type === 'notice' && CUT_OFF_CODES.includes((entry as NoticeEntry).code ?? '') ? entry as NoticeEntry : null;
  }
  return null;
}

// 줄 배열마다 항목 id → 자리. 사건마다 처음부터 훑으면 긴 대화의 재생이 길이의 제곱으로 는다.
const positions = new WeakMap<Row[], Map<string, number>>();

function positionsOf(entries: Row[]): Map<string, number> {
  let at = positions.get(entries);
  if (at === undefined) {
    at = new Map();
    for (let i = 0; i < entries.length; i++) {
      const id = entries[i].entry.id;
      if (id !== undefined && !at.has(id)) at.set(id, i);
    }
    positions.set(entries, at);
  }
  return at;
}

// 새 배열이 색인을 이어 받는다 — 옛 배열은 놓아, 다시 쓰이면 제 것을 새로 만든다.
function handOn(from: Row[], to: Row[], added?: string): Row[] {
  const at = positionsOf(from);
  positions.delete(from);
  if (added !== undefined) at.set(added, to.length - 1);
  positions.set(to, at);
  return to;
}

// 에이전트가 받은 말은 줄로 먼저 오고 줄어든 대기 목록은 그 뒤에 온다 — 그 사이 같은 말이 둘로 보이지 않게 줄이 설 때 내린다.
function taking(state: SessionState, incoming: Entry): SessionState {
  if (incoming.id !== undefined && positionsOf(state.entries).has(incoming.id)) return state;
  // 턴의 첫머리에 서는 안내는 이어 받은 말보다 먼저 온다.
  if (incoming.type === 'notice') return state;
  const m = incoming as UserMessageEntry;
  const handing = state.handing ?? [];
  // 턴이 다른 일을 시작했다 — 이어 받은 말은 이미 다 섰다.
  const none = { ...state, handing: undefined, handingFiles: undefined };
  if (m.type !== 'userMessage') return handing.length === 0 ? state : none;
  const isIt = (text: string) => sameWords(text, m.text);
  const handed = handing.some(isIt);
  if (!m.joined && !handed) return handing.length === 0 ? state : none;
  const [inHanding, inWaiting] = [handing.findIndex(isIt), state.waiting.findIndex(isIt)];
  return { ...state, landed: true, handing: withoutAt(handing, inHanding), handingFiles: withoutAt(state.handingFiles ?? [], inHanding),
    waiting: withoutAt(state.waiting, inWaiting), waitingFiles: withoutAt(state.waitingFiles, inWaiting) };
}

function withoutAt<T>(list: T[], at: number): T[] {
  return at < 0 ? list : list.filter((_, i) => i !== at);
}

/** `texts` 에서 `others` 를 하나씩 뺀 나머지의 자리 — 같은 말이 둘이면 둘로 센다. */
export function leftOver(texts: string[], others: string[]): number[] {
  return others.reduce((left, other) => withoutAt(left, left.findIndex((i) => texts[i] === other)), texts.map((_, i) => i));
}

function putEntry(state: SessionState, workflowId: string, incoming: Entry): SessionState {
  let entry = incoming;
  if (workflowId !== '' && (state.retractedWorkflows ?? []).includes(workflowId)) {
    if (!isMessage(entry)) return state;
    entry = { ...entry, retracted: true } as Entry;
  }
  const at = entry.id === undefined ? -1 : positionsOf(state.entries).get(entry.id) ?? -1;
  // 값을 채운 문장의 id 는 대화에서 한 번만 주어진다 — 뒤 턴이 앞 턴의 id 를 다시 가리켜 그 문장이 다시 오면(조각 없이 글만) 앞 턴의 것을
  // 그대로 둔다. 같은 턴이 다시 보낸 것(공유로 보이는 범위가 바뀐 것)은 다른 항목처럼 갈아 끼운다.
  if (at >= 0 && entry.type === 'dataResponse' && state.entries[at].workflowId !== workflowId) return state;
  const signals = isToolDone(entry) ? withoutKey(state.signals, entry.id as string) : state.signals;
  if (at >= 0) {
    const entries = state.entries.slice();
    entries[at] = { ...entries[at], entry };
    return { ...state, entries: handOn(state.entries, entries), signals };
  }
  const key = entry.id ?? `unknown-${state.entries.length}`;
  return { ...state, entries: handOn(state.entries, [...state.entries, { key, workflowId, entry }], entry.id), signals };
}

function appendDelta(state: SessionState, entryId: string | undefined, text: string): SessionState {
  const at = entryId === undefined ? -1 : positionsOf(state.entries).get(entryId) ?? -1;
  if (at < 0 || typeof (state.entries[at].entry as { text?: unknown }).text !== 'string') return state;
  const entries = state.entries.slice();
  const entry = entries[at].entry as { text: string };
  entries[at] = { ...entries[at], entry: { ...entries[at].entry, text: entry.text + text } as Entry };
  return { ...state, entries: handOn(state.entries, entries) };
}

function isMessage(entry: Entry): boolean {
  return entry.type === 'userMessage' || entry.type === 'agentMessage';
}

/**
 * 이 말부터 아래를 이 화면에서도 물린다 — 서버가 물린 뒤에만 부른다(먼저 지우면 실패했을 때 화면에만 없는 대화가 생긴다).
 * 말은 물러난 표시를 달고 남아 한 줄로 접히고, 그 밖의 항목(도구 호출 등)은 빠진다 — 서버가 다시 읽어 줄 때와 같은 모양이다.
 *
 * @param workflowIds 서버가 알린, 통째로 물러난 턴. 있으면 아래에 있어도 그 밖의 턴의 것(나중에 공유한 앞 턴의 답)은 그대로 둔다.
 * @param above 물리기보다 앞선 줄의 key — 뒤늦게 접을 때 준다. 턴이 없는 말은 여기 든 것만 접는다. 없으면 지금 선 줄이 모두 앞선 것이다.
 */
export function retractFrom(state: SessionState, entryId: string, workflowIds?: string[], above?: ReadonlySet<string>): SessionState {
  const at = state.entries.findIndex((e) => e.entry.id === entryId);
  if (at < 0) return state;
  const whole = new Set(workflowIds);
  const from = state.entries[at].workflowId;
  const isCut = (r: Row, i: number) => whole.has(r.workflowId)
    || i >= at && (workflowIds === undefined || r.workflowId === from && from !== '' || r.workflowId === '' && (above === undefined || above.has(r.key)));
  const workflows = new Set([...(state.retractedWorkflows ?? []), ...whole]);
  const entries = state.entries.flatMap((r, i) => {
    // 보이스와 나눈 말은 고친 질문에 딸린 것이 아니다.
    if (!isCut(r, i) || r.entry.type === 'voiceTalk') return [r];
    if (r.workflowId !== '') workflows.add(r.workflowId);
    return isMessage(r.entry) ? [{ ...r, entry: { ...r.entry, retracted: true } as Entry }] : [];
  });
  return { ...state, entries, retractedWorkflows: [...workflows] };
}

/** 물러난 말인가. */
export function isRetracted(row: Row): boolean {
  return (row.entry as { retracted?: boolean }).retracted === true;
}

function isToolDone(entry: Entry): boolean {
  return entry.type === 'toolCall' && (entry as ToolCallEntry).state !== 'run';
}

function withoutKey<T>(map: Record<string, T>, key: string): Record<string, T> {
  const { [key]: _gone, ...rest } = map;
  return rest;
}

/** 지금 도는 도구 호출. 턴이 끝났거나 `state` 가 run 이 아니면 없다. */
export function runningTool(state: SessionState): ToolCallEntry | null {
  if (state.workflowId === null) return null;
  for (let i = state.entries.length - 1; i >= 0; i--) {
    const entry = state.entries[i].entry;
    if (entry.type === 'toolCall' && (entry as ToolCallEntry).state === 'run' && state.entries[i].workflowId === state.workflowId) {
      return entry as ToolCallEntry;
    }
  }
  return null;
}

/** 모델이 생각하는 중 — 턴은 도는데 도구도 사람 대기도 없다. */
export function isThinking(state: SessionState): boolean {
  if (state.workflowId === null || state.phase === 'asking') return false;
  if (runningTool(state) !== null) return false;
  return !state.entries.some((e) => {
    if (e.entry.type !== 'question') return false;
    const question = e.entry as QuestionEntry;
    return question.state === 'open' && question.async !== true;
  });
}

/** 도는 도구의 경과(ms). 마지막 신호가 있으면 거기서 이어 세고, 없으면 시작 시각에서 센다. */
export function toolElapsedMs(tool: ToolCallEntry, signal: ToolSignal | undefined, now: number): number {
  if (signal) return signal.elapsedMs + Math.max(0, now - signal.receivedAt);
  return tool.startedAt === undefined ? 0 : Math.max(0, now - tool.startedAt);
}

/** 서브에이전트 아래로 접힌 항목 id — 부모 `task` 가 이 대화에 있는 자식의 도구 호출. 부모를 모르는 것은 접지 않고 그대로 보인다. */
export function foldedIntoTasks(entries: Row[]): Set<string> {
  const tasks = new Set(entries.filter((e) => e.entry.type === 'task').map((e) => e.entry.id));
  const folded = new Set<string>();
  for (const e of entries) {
    const parentId = e.entry.type === 'toolCall' ? (e.entry as ToolCallEntry).parentId : undefined;
    if (parentId !== undefined && tasks.has(parentId)) folded.add(e.key);
  }
  return folded;
}

/** 이 서브에이전트가 부른 도구 호출들, 도착한 순서대로. */
export function childrenOfTask(entries: Row[], task: TaskEntry): Row[] {
  return entries.filter((e) => e.entry.type === 'toolCall' && (e.entry as ToolCallEntry).parentId === task.id);
}

/** 셸 명령을 돌리는 도구 — 종류를 싣지 않던 때의 기록은 이 호출이 낳은 일도 서브에이전트로 남겼다. */
const SHELL_TOOLS = new Set(['Bash', 'Monitor']);

// 합친 줄은 호출과 일이 그대로면 같은 객체다 — 다른 사건이 올 때마다 다시 그려지지 않는다.
const joinedRows = new WeakMap<Row, { task: Entry; row: Row }>();

function joinedRow(caller: Row, task: TaskEntry): Row {
  const kept = joinedRows.get(caller);
  if (kept?.task === task) return kept.row;
  const call = caller.entry as ToolCallEntry;
  const entry: ToolCallEntry = task.state === 'fail' ? { ...call, state: 'fail' }
    : { ...call, background: task.state === 'stopped' ? 'stopped' : 'run' };
  const row = { ...caller, entry };
  joinedRows.set(caller, { task, row });
  return row;
}

/**
 * 도구 호출이 백그라운드에 남긴 일을 그 호출의 줄에 합친다 — 그 일은 줄로 서지 않고, 호출의 줄이 그 일이 어떻게 됐는지 말한다. 부른
 * 호출이 이 대화에 없으면 합치지 않는다.
 */
export function withBackground(entries: Row[]): Row[] {
  if (!entries.some((e) => e.entry.type === 'task')) return entries;
  const at = positionsOf(entries);
  const joined = new Map<Row, Row>();
  const gone = new Set<Row>();
  for (const row of entries) {
    if (row.entry.type !== 'task') continue;
    const task = row.entry as TaskEntry;
    const caller = task.parentId === undefined ? undefined : entries[at.get(task.parentId) ?? -1];
    if (caller?.entry.type !== 'toolCall') continue;
    const call = caller.entry as ToolCallEntry;
    if (task.kind !== 'background' && !SHELL_TOOLS.has(call.name)) continue;
    gone.add(row);
    // 아직 돌아오지 않았거나 실패한 호출은 제 상태가 맞다.
    if (call.state !== 'ok' || task.state === 'ok') continue;
    joined.set(caller, joinedRow(caller, task));
  }
  if (gone.size === 0) return entries;
  return entries.filter((row) => !gone.has(row)).map((row) => joined.get(row) ?? row);
}
