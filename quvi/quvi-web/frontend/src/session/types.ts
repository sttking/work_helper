import type { CardSection, Change } from '../components/ChangeTable';
import type { MessageReaction } from './chat/Reactions';
// 계약 예제(contracts/fixtures)가 보이는 JSON 의 읽는 쪽 모양. 모르는 속성은 무시하고 모르는 type 은 버리지 않고 UnknownEntry 으로 넘긴다.
import type { Breakdown } from './data/breakdown';

export type SessionPhase = 'idle' | 'running' | 'background' | 'asking';

/** 항목을 쓴 쪽. `id` 는 참가자 목록의 `id` 와 같은 값이고 `name` 은 보일 이름의 사본이라 없을 수 있다. */
export interface Author {
  kind: 'person' | 'agent';
  id: string;
  name?: string;
}

/**
 * 항목을 볼 수 있는 범위. `requester` 는 그 턴을 일으킨 사람만 본다 — 없으면 대화 전체다. 공유하면 에이전트 메시지는 같은 id 로
 * 이 값 없이 다시 온다.
 */
export type Visibility = 'requester' | 'session';

export interface UserMessageEntry {
  type: 'userMessage';
  id: string;
  text: string;
  joined?: boolean;
  author?: Author;
  visibility?: Visibility;
  /** 질문을 고쳐 물러난 말 — 화면이 한 줄로 접는다. 물러난 Node 는 오지 않는다. */
  retracted?: boolean;
  /** 이 말과 함께 보낸 작업 공간의 파일 — 말풍선 아래 칩. */
  attachments?: { name: string; size?: number }[];
  /** 말한 때(epoch ms, 서버의 시계). */
  at?: number;
  /** 사람이 치지 않은 말의 유래 — 맡긴 첫 일 · 기본 채팅이 전한 말 · 서브 세션의 소식 · 기다리던 일의 소식. 없으면 사람이 친 말이다. */
  origin?: 'brief' | 'relayed' | 'report' | 'waited' | 'again';
  reactions?: MessageReaction[];
  /** 보이스로 한 부탁이다 — `text` 는 부탁뿐이고, 에이전트에게 함께 간 것은 오지 않는다. */
  spoken?: boolean;
  /** `report` 가 싣는 소식들. */
  reports?: WorkReport[];
}

/** 서브 세션 하나의 소식 — 화면은 이것으로 어느 작업의 결과인지와 파일을 그린다. */
export interface WorkReport {
  sessionId: string;
  title?: string;
  status: 'completed' | 'interrupted' | 'failed' | 'asking' | 'idle' | 'held';
  files?: string[];
}

export interface AgentMessageEntry {
  type: 'agentMessage';
  id: string;
  text: string;
  reactions?: MessageReaction[];
  phase?: 'commentary' | 'final';
  author?: Author;
  visibility?: Visibility;
  retracted?: boolean;
  /** 말한 때(epoch ms, 서버의 시계). */
  at?: number;
}

export interface ToolCallEntry {
  type: 'toolCall';
  id: string;
  name: string;
  target?: string;
  server?: string;
  state: 'run' | 'ok' | 'fail';
  /** 실패한 호출의 까닭 코드 — 목적이 없어 quvi 가 거절했으면 `INQUIRY_PURPOSE_REQUIRED`. */
  errorCode?: string;
  startedAt?: number;
  endedAt?: number;
  stopReason?: 'person' | 'timeout';
  /** 부른 인자의 JSON 글(서버가 자른다) — SQL 을 못 보는 사람에게는 그 문장이 빠져 온다. */
  input?: string;
  chars?: number;
  /** 서브에이전트가 부른 도구면 그 `task` 의 id. 부모의 도구면 없다. */
  parentId?: string;
  /** 호출은 돌아왔고 그 일은 백그라운드에 남았다 — 화면이 `withBackground` 로 단다. 서버는 보내지 않는다. */
  background?: 'run' | 'stopped';
  visibility?: Visibility;
  /** 이 호출이 낸 데이터 표의 머리, 낸 순서대로. 행은 펼칠 때 보는 사람의 권한으로 다시 읽는다(`readTable`). */
  tables?: TableHead[];
  /** SQL 을 받는다고 밝힌 도구를 Orchestrator 가 직접 불러 돌린 문장. SQL 하한선 위 요청자에게만 온다. */
  sql?: string;
  /**
   * 이 호출의 결과를 그리는 화면(`ui://`, MCP Apps) — 결과는 오지 않는다. 화면이 보는 사람으로 `input`(이 호출의 인자)으로 그 도구를
   * 다시 불러 읽는다.
   */
  screen?: { uri: string; input: Record<string, unknown> };
  /** 이 호출의 결과를 quring 이 두었다 — 그 도구에 붙은 Tool Screen 이 그것으로 그린다. 결과는 오지 않는다(`readToolScreen`). */
  resultKept?: boolean;
}

/**
 * 데이터 표의 머리 — 행은 없다. 답의 SQL 항목 하나에 하나씩 차례로 오고 실패한 항목도 선다(`error` 만, 열은 비었다). `rowCount` 는
 * 호출이 받은 행 수, `more` 는 소스에 행이 더 있었다는 뜻이다. `accessRules` 는 요청한 사람 자신의 화면에만 온다.
 */
export interface TableHead {
  columns: TableColumn[];
  rowCount?: number;
  more?: boolean;
  largeResult?: boolean;
  /** 적재 이름. */
  name?: string;
  /** 데이터 에이전트가 쓴 문장 — Access Rule 을 넣기 전. */
  sql?: string;
  notRerunnable?: string;
  error?: string;
  queryBreakdown?: Breakdown;
  accessRules?: AccessRule[];
  /** 사람에게 건넬 결과 파일 링크(형식 → 주소) — 열면 QUVI 가 연 사람의 Access Rule·Masking 으로 행을 준다. */
  downloads?: Record<string, string>;
}

export interface TableColumn {
  name: string;
  label?: string;
  type?: string;
}

/** 이 SQL 에 실제로 들어간 Access Rule 의 사용자용 사본 — 규칙 식·권한값은 오지 않는다. */
export interface AccessRule {
  table: string;
  type: string;
  description?: string;
}

/** 펼친 표의 한 쪽 — 보는 사람의 권한으로 다시 읽은 행. `more` 면 다음 쪽은 `offset` + 받은 행 수에서 시작한다. */
export interface TablePage {
  columns: { name: string; label?: string }[];
  rows: unknown[][];
  offset?: number;
  rowCount?: number;
  more?: boolean;
}

/**
 * 서브에이전트 하나. `kind` 가 `background` 면 서브에이전트가 아니라 `parentId` 의 호출이 백그라운드에 남긴 일(셸 명령 등)이다.
 * `parentId` 는 그것을 낳은 부모의 `delegate` 호출 id, `lastTool` 은 자식이 마지막으로 부른 도구다.
 */
export interface TaskEntry {
  type: 'task';
  id: string;
  title: string;
  state: 'run' | 'ok' | 'fail' | 'stopped';
  parentId?: string;
  lastTool?: string;
  kind?: 'background';
  visibility?: Visibility;
}

/** 질문 카드의 질문 하나 — `options` 가 없으면 사람이 자기 말로 답한다. 선택지의 `preview` 는 고르기 전에 읽을 글이다. */
export interface AskedQuestion {
  header: string;
  question: string;
  options?: { label: string; description?: string; preview?: string }[];
  multiSelect?: boolean;
}

/** `prompt` 는 질문을 글로 푼 것. `questions` 가 있으면 화면은 질문 카드로 그린다. `answer` 는 카드에 적힌 답의 글. */
export interface QuestionEntry {
  type: 'question';
  id: string;
  kind: 'ask' | 'form';
  prompt: string;
  state: 'open' | 'answered' | 'stale';
  questions?: AskedQuestion[];
  answer?: string;
  /** 턴이 답을 기다리지 않는 질문 — 턴이 끝나도 열려 있고, 답은 사람의 다음 말로 대화에 선다. 기다리던 질문도 사람이 답하지 않고 다른 말을 하면 이렇게 된다. */
  async?: boolean;
  /** 이 카드를 말로 짚는 번호. 번호를 두기 전의 카드에는 없다. */
  no?: string;
  author?: Author;
  visibility?: Visibility;
}

/** 질문 카드의 질문 하나에 대한 답 — 고른 label 과 직접 쓴 말. */
export interface AnswerPart {
  selected: string[];
  text?: string;
}

/** 쓰기 확인 — 요약·행 상한은 도구 선언에서 온다(`origin: declared`). 승인·거절은 대화를 연 사람만 한다. */
export interface ConfirmationEntry {
  type: 'confirmation';
  id: string;
  tool: string;
  summary?: string[];
  rowCap?: number;
  expiresAt?: number;
  state: 'waiting' | 'approved' | 'rejected' | 'expired' | 'cancelled' | string;
  /** 이 카드를 말로 짚는 번호 — {@link QuestionEntry.no} 와 한 줄이다. */
  no?: string;
  origin?: 'declared' | 'model';
  /** What changes, from the current value to the new one — a secret shows a mark, never a value. */
  changes?: ConfirmationChange[];
  /** One line to read before pressing. */
  warning?: string;
  /** Names of the password inputs the card draws; their values leave only in the decision. */
  secretFields?: string[];
  /** The fields the server asks the person to fill on the card; their values leave only in the decision. */
  form?: ConfirmationForm;
  author?: Author;
  visibility?: Visibility;
  /** 더 기다리지 않게 된 때(epoch ms) — 기다리는 동안과 옛 agent 에는 없다. */
  decidedAt?: number;
  /** quring's own page (path and query) where the person types the secret and decides; there only while the card waits. */
  page?: string;
  /**
   * Where to read the screen that stands on this card, as a call's is read; there only while the card waits. `summary` stands in place
   * of the card's own while that screen is drawn: the screen says the rest.
   */
  preview?: { sessionId: string; workflowId: string; callId: string; summary?: string[] };
  /** Present when the card sends a message to a room. */
  message?: ConfirmationMessage;
  /** The arguments of the call quring itself asks about, a line each and none cut. */
  arguments?: string[];
  /** What is no changed item but has to be read before pressing. */
  sections?: CardSection[];
  /** The registered name and host of the server that asks — quring's words, not the server's. Absent for a write of quring's own. */
  source?: string;
  /** Secret field → its name in the person's words. */
  secretNames?: Record<string, string>;
}

/** A message waiting on its card or ended there. `result` comes once the decision was carried out. */
export interface ConfirmationMessage {
  to: string;
  kind: 'direct' | 'group' | 'notice';
  personId?: string;
  text: string;
  /** Files of the conversation's workspace. */
  files?: { name: string; size: number }[];
  result?: 'sent' | 'failed';
  /** The message it answers, as it was when the card came up. */
  replyTo?: { author?: string; text?: string; files?: number };
}

/** A form a server asks with (MCP form elicitation), as the card draws it: a string, a number or a boolean per field. */
export interface ConfirmationForm {
  properties: Record<string, ConfirmationField>;
  required?: string[];
}

export interface ConfirmationField {
  type: 'string' | 'number' | 'integer' | 'boolean';
  title?: string;
  description?: string;
  default?: string | number | boolean;
  enum?: string[];
  enumNames?: string[];
  /** `x-quring-danger`: the server says this choice is hard to undo. */
  oneOf?: { const: string; title?: string; description?: string; 'x-quring-danger'?: boolean }[];
  pattern?: string;
  minLength?: number;
  maxLength?: number;
  minimum?: number;
  maximum?: number;
  /** A picker of the desktop app's that can fill the form; `remote-server` is the only one. Any other is not drawn. */
  'x-quring-picker'?: string;
}

/** The current picture and the new one. `now`·`then`: names of kept images (`/api/branding/images`), absent for the product's own. */
export interface ChangePicture {
  field: string;
  now?: string;
  then?: string;
  /** The new one is the card's: `given` is read from the card, `wanted` is the person's to choose before approving. */
  pick?: 'given' | 'wanted' | string;
}

export interface ConfirmationChange extends Change {
  /** The item is a picture; there only while the card waits. */
  picture?: ChangePicture;
  /** The person may change the new value in this input; there only while the card waits. */
  edit?: ConfirmationField;
}

export interface NoticeEntry {
  type: 'notice';
  id: string;
  level: string;
  code?: string;
  text: string;
  /** What the line is about: the provider or MCP Server of a `failure.*`, the trigger's name of a `trigger.*`. */
  source?: string;
  /** Why, in one line: what a provider gave when it refused a call (`failure.llm.*`), what stopped a trigger (`trigger.*`). */
  detail?: string;
  /** When it was said — only on a line left outside a turn. */
  at?: number;
  /** `ask.asked` has none. `agent.said`, `trigger.failed`, `trigger.off`: the conversation the words are about, titled `source`; absent when it is this one or there is none. */
  sessionId?: string;
}

/** 보이스와 나눈 말, 또는 보이스가 받아적은 회의의 한 토막 — 턴에 속하지 않고, 이어지는 동안 같은 id 로 길어져 다시 온다. */
export interface VoiceTalkEntry {
  type: 'voiceTalk';
  id: string;
  lines: VoiceLine[];
  /** 보이스와 말한 사람. */
  author?: Author;
}

export interface VoiceLine {
  /** `room`: 회의에서 마이크에 들린 말이고 누구인지는 모른다. `far`: 그때 PC 에서 난 말, 곧 화상회의의 상대방이다. `picture`: 그때 회의 창에 새로 뜬 것의 그림이고 `text` 는 파일 이름이다. `gap`: 받아적지 못한 동안이 있었다. */
  by: 'person' | 'voice' | 'room' | 'far' | 'picture' | 'gap';
  text: string;
  /** 말이 시작된 때(epoch ms). */
  at: number;
}

export interface CompactionEntry {
  type: 'compaction';
  id: string;
}

/** 턴이 만들거나 바꾼 결과 파일 — `name` 은 작업 공간 기준(`outputs/…`)이고 내려받는 열쇠다. */
export interface FileEntry {
  type: 'file';
  id: string;
  name: string;
  size?: number;
  author?: Author;
  visibility?: Visibility;
}

/** 작업 공간의 파일 하나 — 올린 것이거나 에이전트가 쓴 것. */
export interface FileItem {
  name: string;
  size?: number;
  modifiedAt?: number;
  /** 사람이 이 대화에 올린 파일 — 첨부 칩이 되고 개수·합계에 든다. 에이전트가 만든 파일과 뽑은 글, zip 에서 풀린 파일은 없다. */
  attached?: boolean;
  /** 올린 zip 안의 파일이 상한이나 쓸 수 없는 이름 때문에 다 풀리지 않았다. */
  partlyUnpacked?: boolean;
  /** 모델이 받기에 큰 그림 — 원본은 그대로 두고 에이전트에게는 줄인 사본이 보인다. */
  shownReduced?: boolean;
}

/** 턴의 할 일 목록 — 턴마다 하나이고, 바뀔 때마다 같은 id 로 통째 다시 온다. */
export interface PlanEntry {
  type: 'plan';
  id: string;
  todos: { content: string; status: 'pending' | 'in_progress' | 'completed' | string }[];
  visibility?: Visibility;
}

/** 작업 공간의 파일 `name` 을 Canvas 의 탭으로 세운다 — 보던 탭은 그대로 앞에 남는다. */
export interface CanvasEntry {
  type: 'canvas';
  id: string;
  name: string;
  /** 파일이 아니라 답을 보일 탭이다 — `name` 은 제목이다. */
  answer?: boolean;
  /** 그 답의 턴 — 없으면 이 항목이 든 턴이다. */
  of?: string;
  visibility?: Visibility;
}

/**
 * 에이전트가 화면에 Canvas 를 보거나(`look`, 보이지 않는 사본) 조작하거나(`control`, 보이는 것) 탭을 말하고 바꿔(`tabs`) 달라는 요청. `app` 은 그 턴을 연
 * 보이스가 띄워 둔 앱에게 하는 것이라 대화 화면은 답하지 않는다. `screen` 은 화면에 무엇이 있는지 묻고, `actions` 가 있으면 그 턴의 말을 한
 * 페이지만 그것을 하고 답한다. `open` 인 동안 그 턴을 일으킨
 * 사람의 화면이 해 보고 `id` 를 질문 id 로 삼아 답한다.
 */
export interface CanvasLookEntry {
  type: 'canvasLook';
  id: string;
  mode: 'look' | 'control' | 'tabs' | 'app' | 'screen';
  name?: string;
  actions?: Record<string, unknown>[];
  /** 에이전트가 답을 기다리는 시간(ms). 지나면 에이전트는 한 일을 모른다고 들으므로 그 뒤에는 아무것도 하지 않는다. */
  waitMs?: number;
  state: 'open' | 'answered' | 'stale';
  visibility?: Visibility;
}

/** 답 뒤에 이어 물을 만한 문장들. */
export interface FollowUpsEntry {
  type: 'followUps';
  id: string;
  questions: string[];
  visibility?: Visibility;
}

/** 값을 채운 문장의 조각 — `expression` 이 있으면 QUVI 가 그 식으로 결과의 전 행에서 채운 값이다. */
export interface DataResponsePart {
  text: string;
  expression?: string;
}

/**
 * 값을 채운 문장 하나(`MakeDataResponse`) — 숫자는 모델이 옮겨 적은 것이 아니라 QUVI 가 채웠다. 답 글이 `[[data_response:<id>]]` 로
 * 가리킨 자리에 서고, 가리키지 않은 것은 답 글 앞에 선다. 따로 한 줄로 서지 않는다.
 */
export interface DataResponseEntry {
  type: 'dataResponse';
  id: string;
  text: string;
  parts?: DataResponsePart[];
  /** 문장을 채운 결과 표 — `name` 은 식에 쓰인 이름이라 보이지 않고 행 수만 보인다. */
  tables?: { name?: string; columns?: string[]; rowCount?: number }[];
  author?: Author;
  visibility?: Visibility;
}

/** 맡긴 질문(`AskData`)의 데이터 에이전트가 지금까지 지난 단계 하나. `status` 는 quvi-data 가 낸 그대로다. */
export interface ToolStep {
  step: string;
  tool?: string;
  status?: string;
  durationMs?: number;
}

export interface UnknownEntry {
  type: string;
  id?: string;
  [key: string]: unknown;
}

export type Entry =
  | UserMessageEntry
  | AgentMessageEntry
  | ToolCallEntry
  | TaskEntry
  | QuestionEntry
  | ConfirmationEntry
  | NoticeEntry
  | VoiceTalkEntry
  | CompactionEntry
  | FileEntry
  | PlanEntry
  | CanvasEntry
  | CanvasLookEntry
  | FollowUpsEntry
  | DataResponseEntry
  | UnknownEntry;

export interface StreamEvent {
  seq: number;
  type: string;
  workflowId?: string;
  /** `message.*` 가 싣는 사람의 말·에이전트의 답. */
  message?: Entry;
  /** `node.*` 가 싣는 Workflow 의 한 단계. */
  node?: Entry;
  /** `messages.retracted` 가 싣는, 고쳐 물린 말 — 이 말부터 아래가 물러났다. */
  entryId?: string;
  /** `messages.retracted` 가 싣는, 통째로 물러난 턴. */
  workflowIds?: string[];
  /** `message.delta` 가 이어 붙이는 답. */
  messageId?: string;
  /** `tool.progress` 가 가리키는 도구 호출. */
  nodeId?: string;
  text?: string;
  state?: SessionPhase;
  title?: string;
  status?: string;
  elapsedMs?: number;
  /** `tool.progress` 가 맡긴 질문을 기다리는 동안 싣는, 데이터 에이전트가 그새 지난 단계 전부. */
  steps?: ToolStep[];
  at?: number;
  /** `words.waiting` 이 싣는, 내가 도는 답에 보탠 말 가운데 에이전트가 아직 받지 않은 것 전부. */
  texts?: string[];
  /** `texts` 가운데 보이스로 한 부탁. */
  spoken?: string[];
  /** `texts` 와 같은 차례로, 그 말과 함께 보낸 파일 이름 — 첨부가 있는 말이 없으면 없다. */
  attachments?: string[][];
  /** `words.waiting` 의 말을 거둘 수 있다 — 없으면 거둘 수 없다. */
  withdrawable?: boolean;
  /** `workflow.completed` 가 끝의 까닭을 실을 때 — 끊긴 턴은 `workflow.owner_lost` · `workflow.restarted`. */
  error?: { code: string; message?: string };
  /** `workflow.completed` 가 싣는다 — 소식이 연 턴이 사람에게 전할 말 없이 끝났다. */
  quiet?: boolean;
  context?: { used?: number; window?: number };
}

/**
 * 목록의 한 줄. 시각은 모두 epoch ms 이고 서버의 시계다. `unread` 는 서버가 `answeredAt` 과 `readAt` 으로 정한 값이다 — 이 화면이
 * 읽음을 올리면 그 둘로 다시 정한다. 서버가 아직 이 칸들을 내지 않으면 모두 없다.
 */
export interface SessionSummary {
  id: string;
  title?: string;
  state: SessionPhase;
  updatedAt: number;
  /** 대화를 연 때(epoch ms). 옛 agent 는 싣지 않는다. */
  createdAt?: number;
  unread?: boolean;
  /** 내게 보이는 에이전트의 마지막 답이 끝난 때. */
  answeredAt?: number;
  /** 에이전트가 도구로 한 말(`agent.said`)이 마지막으로 선 때 — `answeredAt` 과 같으면 그 답은 이 말이다. */
  saidAt?: number;
  /** 내 트리거가 연 턴의 마지막 답이 끝난 때 — `answeredAt` 과 같으면 그 답은 내가 시킨 턴의 것이 아니다. */
  triggerAnsweredAt?: number;
  /** 내 읽음 표시 — 되돌아가지 않는다. */
  readAt?: number;
  pinned?: boolean;
  /** 내 기본 채팅이다 — 켜 둔 동안 첫 쪽에 늘 실린다. */
  defaultChat?: boolean;
  /** 이 대화를 연 기본 채팅과 맡긴 일 한 줄 — 사람이 연 대화에는 없다. */
  parentSessionId?: string;
  task?: string;
  /** 가장 나중 턴이 어떻게 됐나 — 돈 적이 없거나 옛 agent 면 없다. */
  status?: string;
  startedAt?: number;
  endedAt?: number;
  /** 도는 턴이 지금 하는 일 — 계획의 한 줄이거나 도구 이름이다. */
  doing?: string;
}

/** 확인할 메시지 한 줄 — 볼 것이 있는 세션 하나. */
export interface ToCheckRow {
  sessionId: string;
  title?: string;
  /** `waiting`: 내 답이나 승인을 기다린다. `words`: 다른 사람의 말. `trigger`: 시켜 둔 일의 답이나 실패 — 기본 채팅을 끈 동안에만 온다. */
  why: string;
  /** 볼 것이 생긴 때(epoch ms). */
  at: number;
  defaultChat?: boolean;
  /** 기본 채팅의 줄이면 가장 나중에 기다리기 시작한 카드의 세션 — 그 카드가 기본 채팅 자신의 것이면 없다. */
  from?: string;
  /** 사람들의 방이면 그 종류와 부르는 이름 — 줄은 AI 세션이 아니라 그 방을 연다. */
  room?: { kind: 'direct' | 'group' | 'notice'; name: string; personId?: string; /** 읽지 않은 남의 말 수. */ unread?: number };
  /** 안 읽은 말 가운데 나를 태그한 것이 있다 — 사람들의 방의 줄에만. */
  tagged?: boolean;
}

/** 어느 세션의 턴이 나를 기다리는 카드이거나 내가 답한 카드 — `sessionId` 의 카드 그대로이고, 답도 그 세션으로 보낸다. */
export interface SessionCard {
  sessionId: string;
  workflowId: string;
  /** 무슨 일인지 한 줄. */
  about?: string;
  /** 트리거가 연 턴의 것이다. */
  trigger?: boolean;
  /** 서버가 적은, 기다리기 시작한 때. 답한 카드면 답한 때(epoch ms). */
  at: number;
  card: QuestionEntry | ConfirmationEntry;
  /** 다른 사람의 에이전트가 나에게 물은 것이다 — 답은 이 카드로만 간다. */
  asked?: AskedBy;
}

export interface AskedBy {
  by: string;
  /** 왜 묻고 무엇을 찾아봤는가. */
  reason: string;
  /** 앞서 물은 사람. */
  before: string[];
  /** 답이 곧 서버의 쓰기다 — 카드를 열면 서버가 나에게 무엇을 정할지 묻는다. */
  decides?: boolean;
}

/** 결정을 묻는 카드를 열거나 누른 뒤 거기 설 것. `card` 가 없으면 `message` 가 그 자리에 선다. */
export interface AskOpened {
  card?: ConfirmationEntry;
  token?: string;
  state?: string;
  message?: string;
  ended?: boolean;
}

/** 에이전트가 나를 부른 것 하나 — `sessionId` 는 그 말이 선 대화다. */
export interface Call {
  id: string;
  sessionId: string;
  /** epoch ms. */
  at: number;
}

/** 기본 채팅이 연 서브 세션 한 줄 — 연 턴의 답 아래에 작업 카드로 선다. */
export interface SubSession extends SessionSummary {
  openedByWorkflowId?: string;
}

/** 기본 채팅이 맡길 때 적은 것 — 빈 칸은 오지 않는다. */
export interface SessionBrief {
  request?: string;
  requestFiles?: string[];
  goal?: string;
  constraints?: string;
  context?: string;
  scope?: string;
  /** 생기면 알려 달라고 사람이 한 말 그대로. */
  tell?: string;
}

/** 내 대화 목록 스트림의 이벤트. 모르는 `type` 은 읽는 쪽이 버린다. */
export type SessionListEvent =
  | { type: 'session.changed'; sessionId?: string }
  | { type: 'session.read'; sessionId: string; readAt: number };

/** 대화의 참가자 — 사람이거나 에이전트. */
export interface Member {
  id: string;
  kind: 'person' | 'agent';
  name?: string;
  joinedAt?: number;
}

export interface SessionDetail extends SessionSummary {
  brief?: SessionBrief;
  members?: Member[];
  /** 이 대화가 고정한 생각 수준(Effort Preset) — 없으면 답하는 모델의 것. */
  effort?: 'none' | 'low' | 'medium' | 'high';
  /** 이 대화가 고른 모델(등록한 모델의 id) — 없으면 만든 사람의 기본이 답한다. */
  model?: string;
  /** 이 대화가 턴마다 서는 Universe — 열 때 정해져 바뀌지 않는다. 없으면 어느 Universe 에도 서지 않는다(PID-I30). */
  universeId?: number;
  /** 지금 이 대화를 돌리는 오케스트레이터. */
  orchestrator?: 'native' | 'claude' | 'codex';
  /** 기본 채팅이 연 서브 세션 — 초기 상세 응답에 함께 내려와 첫 렌더에서 작업 카드를 동시에 그린다. */
  subSessions?: SubSession[];
}
