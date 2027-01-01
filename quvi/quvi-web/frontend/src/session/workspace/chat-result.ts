// web_quvi chat-js/chat/chat-result.js 를 옮긴 것 — 답의 SQL 들을 결과 패널의 「SQL & 데이터」 탭으로 보낸다.
//
// 자리만 만들고 화면은 옮기지 않는다. 탭은 탭 줄에 서지만, 패널이 저절로 열리거나 열린 패널이 다른 탭으로 넘어가지 않는다 — 대화
// 안의 데이터 상자(DataBox)가 도착을 말하고, 사람이 그것을 눌러 연다.
//
// 답의 SQL 은 목록으로 온다 — 실패한 시도까지 순서대로(도구 호출의 표 머리, `tables[]`). 항목마다 tab 하나가 제 결과(또는 실패)를
// 든다. 진행 중엔 Orchestrator 가 SQL 을 받는 도구로 직접 돌린 문장이 과정 탭으로 붙는다 — 그 SQL 은 답에 항목이 서지 않아 답이 와도
// 남는다. SQL 자리(sqlSteps)가 없는 사람에게는 마지막 성공 항목 하나만 선다.
//
// 행은 답의 기록에 남아 있지 않다 — 탭을 처음 열 때 첫 쪽을 지금 보는 사람의 권한으로 다시 읽는다(`readTable`).
import { t } from '../../i18n';
import { readTable } from '../api';
import type { Row } from '../reducer';
import type { AgentMessageEntry, TableHead, ToolCallEntry, UserMessageEntry } from '../types';
import { failureOf } from '../data/MessageResult';
import { isSuccessItem, lastSuccessItem, toGridResult } from '../data/result-page';
import { QUVI_DATA_SOURCE } from './db-sources';
import type { QueryResult } from './db-sql-pane';
import { SqlTabs, type ItemSpec } from './db-sql-tabs';
import { eventBus } from './event-bus';
import { ChatState } from './state';

/** 한 턴(Workflow)의 표와 그 답의 자리. */
export interface Turn {
  workflowId: string;
  /** 그 턴을 연 말 — 탭·상자의 이름이다. */
  question: string;
  tables: { head: TableHead; toolId: string; n: number }[];
  /** 답(마지막 에이전트 메시지)의 열쇠 — 상자가 그 아래 선다. 답이 없으면 그 턴의 마지막 항목. */
  boxKey: string | null;
  running: boolean;
  /** 답 없이 끝난 턴 — 표들은 답이 아니라 멈추기 전까지 받은 조회다. */
  stopped: boolean;
  /** Orchestrator 가 SQL 을 받는 도구로 직접 돌린 문장들 — 진행 중에도 온다. */
  directSqls: string[];
}

/** 대화의 줄 → 턴마다의 표. 턴의 순서는 대화의 순서다. */
export function turnsOf(entries: Row[], runningWorkflow: string | null): Map<string, Turn> {
  const turns = new Map<string, Turn>();
  for (const row of entries) {
    if (row.workflowId === '') continue;
    let turn = turns.get(row.workflowId);
    if (!turn) {
      turn = { workflowId: row.workflowId, question: '', tables: [], boxKey: null, running: row.workflowId === runningWorkflow,
        stopped: false, directSqls: [] };
      turns.set(row.workflowId, turn);
    }
    const entry = row.entry;
    if (entry.type === 'userMessage' && turn.question === '') {
      turn.question = (entry as UserMessageEntry).text;
    } else if (entry.type === 'agentMessage' && (entry as AgentMessageEntry).phase !== 'commentary') {
      turn.boxKey = row.key;
    } else if (entry.type === 'toolCall') {
      const tool = entry as ToolCallEntry;
      (tool.tables ?? []).forEach((head, n) => turn!.tables.push({ head, toolId: tool.id, n }));
      // 문장을 든 도구 호출은 SQL 을 받는 도구를 Orchestrator 가 직접 부른 것이다 — agent 가 그 도구가 SQL 로 밝힌 인자에서 싣는다.
      if (typeof tool.sql === 'string' && tool.sql.trim() !== '') {
        turn.directSqls.push(tool.sql);
      }
    }
  }
  for (const turn of turns.values()) {
    if (turn.boxKey === null && !turn.running) {
      // 답 없이 끝난 턴 — 그때까지 받은 표는 답이 아니다. 상자는 그 턴의 마지막 줄 아래 선다.
      turn.stopped = true;
      const last = [...entries].reverse().find((r) => r.workflowId === turn.workflowId);
      turn.boxKey = last?.key ?? null;
    }
  }
  return turns;
}

/** 답의 SQL 항목들 — 응답 순서(시도 순서) 그대로. */
function itemsOf(turn: Turn): TableHead[] {
  return turn.tables.map((x) => x.head);
}

export const ChatResult = {
  /** 마지막으로 본 대화의 턴들 — 상자를 누르면 여기서 그 답을 다시 세운다. */
  turns: new Map<string, Turn>(),
  /** 이 대화에서 탭을 세운 답 — 표 머리가 바뀌지 않으면 다시 세우지 않는다. */
  shown: new Map<string, string>(),
  session: null as string | null,
  unsubscribe: [] as (() => void)[],

  init(): void {
    this.unsubscribe.forEach((off) => off());
    this.unsubscribe = [
      // 대화 속 데이터 상자 — 그 항목의 tab 으로 간다. 사람이 누른 것이라 패널이 열린다(auto 가 아니다).
      eventBus.on('chat:open-result-tab', ({ workflowId, index, kept = false }: { workflowId: string; index: number | null; kept?: boolean }) =>
        (kept ? this.openKept(workflowId) : this.openTab(workflowId, index))),
      eventBus.on('ui:surface-policy', () => this.completeShown()),
    ];
  },

  /**
   * 대화의 줄이 바뀌었다. 이 화면에서 돌던 답은 끝나는 대로 탭을 세운다(답의 도착). 이 화면이 열리기 전에 끝난 답(이력)은 결과가 있는
   * 가장 최근 답 하나만 세운다(web_quvi `showLatest`) — 이력은 스트림이 다시 들려주는 것이라 언제 다 왔는지 따로 알리지 않는다. 도는
   * 턴의 직접 실행 SQL 은 과정 탭으로 붙는다. 어느 것도 화면을 옮기지 않는다.
   *
   * @param initial 이력이 다 왔다고 부르는 쪽이 아는 때 — 그러면 끝난 답은 모두 이력이다.
   */
  sync(sessionId: string, entries: Row[], runningWorkflow: string | null, initial = false): void {
    if (this.session !== sessionId) {
      this.session = sessionId;
      this.shown = new Map();
      this.seenRunning = new Set();
      this.historicShown = null;
    }
    this.turns = turnsOf(entries, runningWorkflow);
    if (runningWorkflow && !initial) this.seenRunning.add(runningWorkflow);
    let latestHistoric: Turn | null = null;
    for (const turn of this.turns.values()) {
      const live = this.seenRunning.has(turn.workflowId);
      if (live && ChatState.policy.sqlSteps) {
        // 진행 중의 직접 실행 SQL — 탭만 서고 화면은 그대로다. 같은 문장은 두 번 서지 않는다(openStep). 이력의 것은 다시 세우지
        // 않는다 — 다시 연 답은 그 수만 말한다(DataBoxes).
        turn.directSqls.forEach((sql) => {
          SqlTabs.openStep({ sql, workflowId: turn.workflowId, question: turn.question, kept: true });
        });
      }
      if (turn.running) continue;
      const sig = signature(turn);
      if (this.shown.get(turn.workflowId) === sig) {
        // 뒤늦게 이어 받은 앞의 답이 이미 선 뒤의 답을 밀어내지 않는다.
        if (turn.tables.length > 0) latestHistoric = null;
        continue;
      }
      this.shown.set(turn.workflowId, sig);
      if (turn.tables.length === 0) continue;
      if (live) this.show(turn);
      else latestHistoric = turn;
    }
    if (latestHistoric && latestHistoric.workflowId !== this.historicShown) {
      this.historicShown = latestHistoric.workflowId;
      this.show(latestHistoric);
    }
  },

  /** 이 화면에서 돌고 있는 것을 본 턴 — 끝나면 답의 도착이다. */
  seenRunning: new Set<string>(),
  /** 이력에서 세운 답. */
  historicShown: null as string | null,

  /**
   * 이미 선 항목 tab 으로 옮겨 간다. tab 이 상한에 밀려 닫혔거나 아직 안 섰으면 그 답을 다시 세운다. 그 답의 다른 항목 탭을 닫았어도
   * 다시 세운다 — 닫은 것을 되돌리는 길이 상자다.
   */
  openTab(workflowId: string, index: number | null): void {
    const find = () => SqlTabs.tabs.find((t) => t.kind === 'answer' && t.sourceWorkflowId === workflowId
      && (t.index ?? null) === (index ?? null));
    let found = find();
    if (!found || SqlTabs.answerGroup(found).length < (found.answerSize ?? 0)) {
      const turn = this.turns.get(workflowId);
      if (turn) {
        this.show(turn, { reveal: true });
        found = find();
      }
    }
    if (found) SqlTabs.activate(found.id);
  },

  /** 항목 없이 직접 실행한 SQL 의 과정 탭만 남긴 답 — 그 마지막 탭으로 간다. 상한이 닫았으면 갈 곳이 없다. */
  openKept(workflowId: string): void {
    const tabs = SqlTabs.keptOf(workflowId);
    if (tabs.length > 0) SqlTabs.activate(tabs[tabs.length - 1].id);
  },

  /**
   * 자리(sqlSteps)를 모르는 동안은 닫힌 것으로 세어 답이 마지막 성공 항목 하나로만 선다. 자리가 열리면 그렇게 선 답을 모든 항목으로
   * 다시 세운다 — 상자가 세는 수와 선 탭이 같아야 한다. 탭이 하나도 없는 답은 두어도 상자가 다시 세운다.
   */
  completeShown(): void {
    if (!ChatState.policy.sqlSteps || this.session !== ChatState.currentSessionId) return;
    for (const turn of this.turns.values()) {
      const partial = SqlTabs.tabs.some((t) => t.kind === 'answer' && t.sourceWorkflowId === turn.workflowId
        && t.session === this.session && (t.answerSize ?? 0) < turn.tables.length);
      if (partial) this.show(turn);
    }
  },

  /**
   * 답 하나의 SQL 항목들을 탭으로. 항목이 없는 답은 과정 tab 만 걷는다.
   *
   * @param reveal 사람이 그 답의 상자를 눌렀는가. 참이면 마지막 성공 항목의 탭으로 옮겨 가고 패널이 열린다. 거짓이면(답의 도착·대화를
   *        여는 길) 탭만 서고 화면은 그대로다.
   */
  show(turn: Turn, { reveal = false } = {}): void {
    const items = itemsOf(turn);
    const primary = lastSuccessItem(items);
    const single = !ChatState.policy.sqlSteps;
    const shownItems = single ? (primary ? [primary] : []) : items;

    SqlTabs.openItems({
      workflowId: turn.workflowId,
      items: shownItems.map((head) => itemSpec(turn, head, { primary: head === primary })),
      single,
      activate: reveal,
      auto: !reveal,
    });
  },

  /** 대화를 열었을 때 — 결과가 있는 가장 최근 답 하나만 세운다. */
  showLatest(): void {
    const list = [...this.turns.values()];
    for (let i = list.length - 1; i >= 0; i--) {
      if (list[i].running || list[i].tables.length === 0) continue;
      this.show(list[i]);
      return;
    }
  },

  /** 시험이 처음 상태로 되돌린다. */
  reset(): void {
    this.turns = new Map();
    this.shown = new Map();
    this.seenRunning = new Set();
    this.historicShown = null;
    this.session = null;
  },
};

function signature(turn: Turn): string {
  return turn.tables.map((x) => `${x.toolId}/${x.n}/${x.head.error ? 'e' : x.head.rowCount ?? '?'}`).join(',');
}

/** 그 턴 안의 자리 — 한 턴에 데이터 도구 호출이 여럿이면 호출마다 0 부터 세는 `n` 이 겹친다. */
export function positionOf(turn: Turn, head: TableHead): number {
  return turn.tables.findIndex((x) => x.head === head);
}

/** 항목 하나 → SqlTabs.openItems 의 tab 재료. */
function itemSpec(turn: Turn, head: TableHead, { primary }: { primary: boolean }): ItemSpec {
  const at = turn.tables.find((x) => x.head === head)!;
  const failed = !isSuccessItem(head);
  const failure = failed && head.error ? failureOf(head.error) : null;
  const sessionId = ChatState.currentSessionId;
  const fetchPage = !failed && sessionId
    ? async (offset: number): Promise<QueryResult> => {
      const page = await readTable(sessionId, turn.workflowId, at.toolId, at.n, offset);
      // 쪽의 열에는 형이 없다 — 머리가 든 형을 이름으로 짝지어 숫자 정렬·쉼표를 가른다.
      const grid = toGridResult((page.columns || []).map((c) => ({
        ...c, column: c.name, type: head.columns.find((h) => h.name === c.name)?.type,
      })), page.rows || []);
      return { columns: grid.columns, rows: grid.rows, totalRows: page.rowCount ?? head.rowCount ?? null, hasMore: !!page.more };
    }
    : null;
  return {
    index: positionOf(turn, head),
    stored: true,
    primary,
    stopped: turn.stopped,
    sql: head.sql || '',
    question: turn.question,
    loadName: head.name || '',
    breakdown: head.queryBreakdown ?? null,
    accessRules: head.accessRules ?? null,
    workflowId: turn.workflowId,
    // quvi-data 가 한 문장으로 다시 돌릴 수 없다고 한 항목(notRerunnable)은 돌릴 곳이 없다 — 실행이 그 탭에 없다.
    sourceId: head.notRerunnable ? null : QUVI_DATA_SOURCE,
    error: failed ? (failure?.message || t('chat_conversation.result.failedItem')) : null,
    failure: failure?.failure || '',
    notice: null,
    rows: failed ? null : head.rowCount ?? null,
    // 소스가 앞 행만 준 항목 — rows 는 받은 행 수다.
    more: !failed && head.more === true,
    result: null,
    fetchPage,
    // 파일은 그 항목의 자리로 받는다 — 화면 도구가 없는 quvi 면 그 항목의 링크로 연다.
    csvRef: !failed ? { workflowId: turn.workflowId, node: at.toolId, table: at.n, downloads: head.downloads ?? null } : null,
    // 해제 요청이 가리키는 좌표 — agent 의 Workflow 와 그 안의 도구 호출·표 자리. quvi 의 Workflow 는 agent 가 옮긴다.
    releaseRef: !failed ? { workflowId: turn.workflowId, node: at.toolId, table: at.n } : null,
  };
}
