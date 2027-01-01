// web_quvi chat-js/chat/db-sql-tabs.js 를 옮긴 것 — 데이터 패널의 탭 줄. 판단은 그대로이고, 줄을 그리는 것만 화면(TabStrip.tsx)이 한다.
//
// 탭은 묶음(set)으로 산다 — 줄에는 지금 연 묶음 하나만 선다. 대화 속 데이터 상자 하나가 묶음 하나다(그 답의 SQL 결과들, 도는 답의
// 과정 탭 포함: `turn:{workflowId}`). 탭 줄의 [+] 로 사람이 연 것(빈 편집기·저장 SQL)은 그 대화의 「직접 연 데이터」
// 묶음(`manual`)이고, [+] 는 그 묶음에만 선다.
//
// 탭은 대화의 것이다. 대화를 바꾸면 줄도 그 대화의 것만 보인다. 답이 세운 탭은 대화를 떠날 때 버린다(답의 표로 다시 세울 수 있다).
// 「직접 연 데이터」 는 그 대화에 묶인 채 이 화면이 떠 있는 동안 남는다 — 서버에 남기지 않으므로 새로 고침 뒤에는 답이 낸 것만
// 돌아온다.
//
// 탭 하나 = 본문에 뜨는 것 하나 + 그것을 부른 SQL + 그것이 선 소스. 활성 탭의 SQL 이 편집기에 있고 활성 탭의 표가 본문에 있다.
// 본문에 뜨는 것은 두 종류다 — 임의 SELECT 의 결과(`query`)와 테이블 미리보기(`table`). 미리보기 탭의 편집기 SQL 은 그 테이블을
// 향한 초안이고, 그 초안을 고쳐 실행하면 결과는 자기 탭을 새로 얻는다.
// 과정 SQL 은 실행하지 않는다 — 보는 것이 목적이고, 돌릴지는 사용자가 정한다. 답이 오면 과정 탭은 항목 탭으로 바뀐다.
//
// 사람이 손댄 탭(touched)은 묻지 않고 사라지지 않는다 — 닫기·대화 바꾸기는 먼저 묻고, 상한·답 도착·같은 대화 다시 읽기는 그
// 탭을 건너뛴다. 저장 안 된 문장은 그 탭에만 있다.
import { t } from '../../i18n';
import { confirmDialog } from '../../components/ConfirmDialog';
import { saveSettings } from '../../settings/api';
import { tn } from '../data/breakdown';
import type { Breakdown } from '../data/breakdown';
import type { AccessRule } from '../types';
import type { CtxMenuItem, CtxMenuSeparator } from '../data/CtxMenu';
import { TableError } from '../api';
import { ClosedTabs } from './closedTabs';
import { DataError, runSql } from './data-api';
import { DbSources } from './db-sources';
import { SqlCatalog } from './db-sql-catalog';
import { DbSqlPane, type QueryResult } from './db-sql-pane';
import { DbTableView, type ResultRef, type ResultLike } from './db-table-view';
import { InquiryPurpose } from './inquiry-purpose';
import type { ReleaseRef } from './release-request';
import { eventBus } from './event-bus';
import { AppliedAccess, QueryBreakdown } from './info';
import { NARROW } from './narrow';
import { formatSql } from './sql-format';
import { ChatState } from './state';
import { notify } from './store';
import { Workspace } from './workspace';

/** 탭 줄이 이보다 길어지면 탭을 고르는 일 자체가 일이 된다. */
export const MAX_TABS = 12;
/** 사람이 연 탭의 묶음 — 대화마다 하나. */
export const MANUAL_SET = 'manual';
/** 아직 서버 id 가 없는 새 대화. */
const NEW_CONVERSATION = '__new__';
/** 이 화면에서 지운 대화 — 다시 열 수 없으니 그 대화에 묶인 직접 연 데이터도 돌아올 길이 없다. */
const deletedConversations = new Set<string>();

function conversationKey(): string {
  return ChatState.currentSessionId || NEW_CONVERSATION;
}

function turnSet(workflowId: string): string {
  return `turn:${workflowId || ''}`;
}

/** 화면이 대화 `key` 를 떠나면 돌아올 길이 없는 탭인가 — 답이 세운 탭 전부와, 아직 id 가 없는 새 대화를 떠날 때 그 대화에서 연 탭. */
function lostOnLeave(tab: Tab, key: string): boolean {
  return tab.set !== MANUAL_SET || (key === NEW_CONVERSATION && tab.session === NEW_CONVERSATION);
}

/** 볼 자리를 다 닫았을 때. */
function emptyMessage(): string {
  return DbSqlPane.hidden ? t('chat_db.dbSqlTabs.emptyHidden') : t('chat_db.dbSqlTabs.empty');
}

/** 항목 탭의 다음 쪽을 받는다 — 그리드 입력으로 바꾼 행과 전체 행 수·뒤에 더 있는지. */
export type FetchPage = (offset: number) => Promise<QueryResult>;

export type TabKind = 'answer' | 'step' | 'query' | 'saved';

export interface Owner {
  kind: 'chat' | 'adhoc' | 'saved';
  key?: string;
  id?: unknown;
}

export interface Tab {
  id: number;
  kind: TabKind;
  set: string;
  session: string;
  title: string;
  heading?: string;
  tooltip: string;
  sql: string;
  result: QueryResult | null;
  error: string | null;
  failure?: string;
  notice?: string | null;
  /** 답이 낸 결과를 다시 받지 못했다 — `reason` 은 데이터 서버가 쓴 거절이고, 그 밖의 까닭이면 비어 있다. */
  unread?: { reason: string } | null;
  hint: string;
  dirty: boolean;
  sqlChanged?: boolean;
  workflowId: string;
  source: number | null;
  owner: Owner;
  // 항목 탭
  itemKey?: string;
  index?: number | null;
  primary?: boolean;
  stopped?: boolean;
  answerSize?: number;
  answerPrimary?: boolean;
  question?: string;
  rows?: number | null;
  more?: boolean;
  loadName?: string;
  fetchPage?: FetchPage | null;
  csvRef?: ResultRef | null;
  /** 답의 결과의 좌표 — 결과 옆 해제 요청 줄이 읽는다. 다시 돌린 결과·실패한 항목에는 없다. */
  releaseRef?: ReleaseRef | null;
  breakdown?: Breakdown | null;
  evidence?: unknown;
  accessRules?: AccessRule[] | null;
  sourceWorkflowId?: string;
  sourceId?: number | null;
  rerunnable?: boolean;
  loading?: boolean;
  // 과정 탭
  kept?: boolean;
  // 저장물 탭
  /** 그 저장물이 든 문장 — 편집기 문장이 이것 그대로면 실행은 저장물의 좌표에서 돈다(RunSavedSql). */
  savedSql?: string;
  readOnly?: boolean;
  readOnlyBadge?: string;
  sqlFolded?: boolean | null;
}

/** ChatResult 가 만든 항목 하나의 재료. */
export interface ItemSpec {
  index: number | null;
  stored: boolean;
  primary?: boolean;
  stopped?: boolean;
  sql: string;
  question?: string;
  loadName?: string;
  breakdown?: Breakdown | null;
  evidence?: unknown;
  accessRules?: AccessRule[] | null;
  workflowId?: string;
  sourceId?: number | null;
  error?: string | null;
  failure?: string;
  notice?: string | null;
  rows?: number | null;
  more?: boolean;
  result?: QueryResult | null;
  fetchPage?: FetchPage | null;
  csvRef?: ResultRef | null;
  releaseRef?: ReleaseRef | null;
}

export type RowCell = { tab: Tab } | { mids: Tab[] };

export interface MidsMenu {
  x: number;
  y: number;
  items: (CtxMenuItem | CtxMenuSeparator)[];
}

type Outcome = { result?: QueryResult | null; error?: string | null; source?: number | null };

export const SqlTabs = {
  /** 왼쪽부터 화면 순서 그대로. */
  tabs: [] as Tab[],
  activeId: null as number | null,
  /** 줄에 선 묶음. null 이면 데이터 패널에 볼 것이 없다. */
  currentSet: null as string | null,
  /** 묶음마다 마지막으로 보던 탭 — 다른 상자에 다녀와도 그 묶음의 보던 자리로 돌아온다. */
  lastInSet: new Map<string, number>(),
  seq: 0,
  adhocSeq: 0,
  /** 편집기가 돌리는 중인 문장이 보내질 때의 활성 탭 id(없으면 null)와 소스. 결말이 오면 비운다. */
  pendingRun: null as { tabId: number | null; source: number | null } | null,
  /** 본문의 SQL 이 접혀 있는가(`#dataView.is-sql-folded`). */
  folded: false,
  /** 중간 조회를 접은 칸이 연 메뉴. */
  midsMenu: null as MidsMenu | null,
  unsubscribe: [] as (() => void)[],

  init(): void {
    this.unsubscribe.forEach((off) => off());
    this.unsubscribe = [
      // 대화를 지웠다 — 화면의 대화면 다음 대화를 세우는 clear 가 옮긴다. 다른 대화면 그 대화의 손댄 탭을 지금 대화의 직접 연
      // 데이터로 지금 옮긴다(손대지 않은 것은 버린다).
      eventBus.on('chat:conversation-deleted', ({ sessionId }: { sessionId: string }) => {
        deletedConversations.add(sessionId);
        const key = conversationKey();
        if (sessionId === key) return;
        this.discard((t) => t.session === sessionId && !this.touched(t));
        this.tabs.forEach((t) => {
          if (t.session === sessionId) {
            t.set = MANUAL_SET;
            t.session = key;
          }
        });
        this.render();
      }),
      // 탭 줄의 [+] — 이 대화의 직접 연 데이터가 있으면 그 묶음을 보이며 목록을 연다.
      eventBus.on('workspace:show-manual', () => this.showSet(MANUAL_SET)),
      eventBus.on('db:query-started', () => {
        this.pendingRun = { tabId: this.activeId, source: DbSources.activeId() };
      }),
      // 편집기에서 실행한 결과는 활성 탭의 것이 된다 — 편집기가 곧 활성 탭이라서. 거부 사유도 결과다.
      eventBus.on('db:query-ran', ({ sql, result }: { sql: string; result: QueryResult }) => this.captureOutcome(sql, { result })),
      eventBus.on('db:query-failed', ({ sql, message }: { sql: string; message: string }) => this.captureOutcome(sql, { error: message })),
      // 한 답의 SQL 을 다 보이는 자리를 끄면 과정 탭과, 답마다 마지막 성공 항목 외의 항목 탭이 걷힌다(사람이 고친 것은 남는다).
      eventBus.on('ui:surface-policy', () => {
        if (ChatState.policy.sqlSteps) return;
        this.captureEditor();
        this.tabs.filter((t) => !this.touched(t) && (t.kind === 'step' || (t.kind === 'answer' && !t.primary)))
          .forEach((t) => this.remove(t.id));
      }),
      // 본문을 다른 것이 가져갔다. 우리가 낸 것은 viaTab 으로 걸러낸다.
      eventBus.on('db:body-owner', (owner: { viaTab?: number }) => {
        if (!owner?.viaTab) this.deactivate();
      }),
    ];
    DbSqlPane.workflowOf = () => this.active()?.workflowId || undefined;
    DbSqlPane.savedOf = () => {
      const tab = this.active();
      return tab?.owner?.kind === 'saved' && tab.savedSql != null ? { id: Number(tab.owner.id), sql: tab.savedSql } : null;
    };
    this.render();
  },

  /** SQL 접기 — 상태는 탭이 든다. 탭을 옮겨 다녀도 그 탭에서 편 문장은 편 채로 남는다. */
  toggleFold(): void {
    const tab = this.active();
    if (!tab) return;
    tab.sqlFolded = !this.isFolded(tab);
    // 답 탭에서 고른 것은 다음 답 탭의 기본이 된다 — 사람마다 고르는 표시 방식이라 서버에 둔다. 좁은 화면에서 연 것은 그 탭만의
    // 것이다 — 넓은 화면의 기본을 바꾸지 않는다. 결과를 못 받아 화면이 접어 둔 것을 편 것도 그 탭만의 것이다.
    if (tab.kind === 'answer' && !tab.unread && !NARROW.matches) {
      ChatState.answerSqlFolded = tab.sqlFolded;
      saveSettings({ answerSqlFolded: tab.sqlFolded }).catch((err) => {
        console.warn('Failed to save answerSqlFolded setting:', err);
      });
    }
    this.applyFold(tab);
  },

  active(): Tab | null {
    return this.tabs.find((t) => t.id === this.activeId) || null;
  },

  /** 지금 대화의 한 묶음 — 줄에 서는 탭들. */
  inSet(set?: string | null): Tab[] {
    const key = conversationKey();
    const wanted = set === undefined ? this.currentSet : set;
    return this.tabs.filter((t) => t.session === key && t.set === wanted);
  },

  /** 이 turn 에서 답이 와도 남은 과정 탭(직접 실행한 SQL) — 답에 항목이 없으니 그 답의 데이터 상자가 이 탭으로 가는 유일한 길이다. */
  keptOf(workflowId: string): Tab[] {
    if (!workflowId) return [];
    return this.tabs.filter((t) => t.kind === 'step' && t.kept && t.workflowId === workflowId);
  },

  /**
   * 묶음 하나를 줄에 세운다 — 그 묶음에서 마지막으로 보던 탭으로, 없으면 맨 끝 탭으로 간다. 「직접 연 데이터」 가 비었으면 빈
   * 줄([+] 만)로 선다.
   * @return 옮겨 갔는지
   */
  showSet(set: string): boolean {
    const tabs = this.inSet(set);
    if (tabs.length === 0) {
      if (set !== MANUAL_SET) return false;
      this.captureEditor();
      this.activeId = null;
      this.currentSet = set;
      if (!Workspace.selectSql()) return false;
      this.showEmpty();
      this.render();
      return true;
    }
    const last = this.lastInSet.get(`${conversationKey()}|${set}`);
    const target = tabs.find((t) => t.id === last) || tabs[tabs.length - 1];
    return this.activate(target.id);
  },

  /**
   * 이 탭의 내용이 나온 답의 (turn, 항목 번호) — 판정이 여기 하나뿐이다. 항목 탭에만 출처가 있다. null 은 "모름" 이 아니라
   * turn 출처 없음이다.
   */
  sourceTurnOf(tab: Tab | null, sql: string | null = null): { workflowId: string; index: number | null; sqlEdited: boolean } | null {
    if (!tab || tab.kind !== 'answer' || !tab.sourceWorkflowId) return null;
    return { workflowId: tab.sourceWorkflowId, index: tab.index ?? null, sqlEdited: this.sqlEdited(tab, sql) };
  },

  /**
   * 돌아온 문장이 탭이 들고 있던 것과 다른가. 끝 공백 차이는 고친 것이 아니다 — 탭이 든 것은 포매터가 낸 문장이고 편집기가 주는
   * 것은 다듬은 문장이다.
   */
  sqlEdited(tab: Tab | null, sql: string | null = null): boolean {
    if (!tab) return false;
    if (this.touched(tab)) return true;
    return sql != null && sql.trim() !== (tab.sql || '').trim();
  },

  /**
   * 사람이 손댄 탭인가 — 고친 뒤 아직 안 돌렸거나(dirty) 고쳐서 돌린(sqlChanged) 탭, 또는 손으로 연 질의에 문장이 든 탭. 실행은
   * dirty 를 지우고 sqlChanged 를 남기므로 한쪽만 보면 가장 흔한 편집(고치고 Run)이 보호에서 빠진다.
   */
  touched(tab: Tab): boolean {
    return !!(tab.dirty || tab.sqlChanged || (tab.kind === 'query' && tab.sql?.trim()));
  },

  /** 페이지를 떠나면 사라질 고친 탭. 브라우저가 떠나기 직전에 부르는 판정이라 탭을 바꾸면 안 된다(captureEditor 를 부르지 않는다). */
  editedTabs(): Tab[] {
    const active = this.active();
    const typing = !!active && DbSqlPane.readSql() !== active.sql;
    return this.tabs.filter((t) => this.touched(t) || (typing && t === active));
  },

  /**
   * 답 하나의 SQL 항목들을 탭으로 세운다. 이 turn 의 과정 탭은 걷는다(직접 실행한 SQL 의 것은 빼고). 과정 탭을 걷은 뒤에 연다.
   * 같은 항목의 탭이 있으면 그 자리를 다시 쓴다. 사람이 고친 탭은 덮지 않고 새 탭이 선다.
   *
   * @param single 한 답에 한 탭만 두는가. 그 turn 의 다른 항목 탭을 걷는다.
   * @param activate 마지막 성공 항목(성공이 없으면 마지막 항목)으로 옮겨 갈지.
   * @param auto 옮겨 가는 것이 사람이 고른 것이 아닌가. 그러면 닫힌 패널을 열지 않는다.
   */
  openItems({ workflowId, items, single = false, activate = true, auto = true }:
    { workflowId: string; items: ItemSpec[]; single?: boolean; activate?: boolean; auto?: boolean }): void {
    this.captureEditor();
    const keys = new Set(items.map(itemKey));
    // 직접 실행한 SQL 의 과정 탭(kept)은 걷지 않는다 — 그 SQL 은 답에 항목으로 서지 않아 이 탭이 유일한 자리다.
    const lost = this.discard((t) => t.workflowId === workflowId && !this.touched(t)
      && ((t.kind === 'step' && !t.kept) || (single && t.kind === 'answer' && !keys.has(t.itemKey ?? ''))));

    let target: Tab | null = null;
    const arrived: Tab[] = [];
    for (const item of items) {
      const spec: Omit<Tab, 'id'> = {
        kind: 'answer',
        itemKey: itemKey(item),
        index: item.index,
        primary: !!item.primary,
        stopped: !!item.stopped,
        // 이 답이 낸 항목 수와 답의 표 유무 — 중간 조회나 답의 표 탭을 닫아도 남은 표의 이름은 그대로다.
        answerSize: items.length,
        answerPrimary: items.some((i) => i.primary),
        title: item.loadName || shorten(item.question) || t('chat_db.dbSqlTabs.sqlResult'),
        heading: item.loadName || oneLine(item.question) || t('chat_db.dbSqlTabs.sqlResult'),
        question: item.question || '',
        rows: item.rows ?? null,
        more: !!item.more,
        loadName: item.loadName || '',
        tooltip: item.question || '',
        sql: formatSql(item.sql || '', item.stored ? dbTypeOf(item.sourceId ?? null) : null),
        result: item.result ?? null,
        error: item.error ?? null,
        failure: item.failure || '',
        notice: item.notice ?? null,
        unread: null,
        fetchPage: item.fetchPage ?? null,
        csvRef: item.csvRef ?? null,
        releaseRef: item.releaseRef ?? null,
        breakdown: item.breakdown ?? null,
        evidence: item.evidence ?? null,
        accessRules: item.accessRules ?? null,
        // workflowId 는 이 답의 탭 묶음(상한·제자리 교체)이고, 출처는 표를 만든 답의 turn 이다.
        workflowId: workflowId || '',
        set: turnSet(workflowId),
        session: conversationKey(),
        sourceWorkflowId: item.workflowId || workflowId || '',
        // 소스 목록이 아직 안 왔을 수 있어 id 만 들고, 옮겨 갈 때 확인한다(resolveSource).
        sourceId: item.stored ? item.sourceId ?? null : null,
        source: null,
        rerunnable: !item.stored,
        owner: { kind: 'chat' },
        hint: '',
        dirty: false,
        sqlChanged: false,
        loading: false,
      };
      const found = this.tabs.find((t) => t.kind === 'answer' && t.workflowId === spec.workflowId
        && t.session === spec.session && t.itemKey === spec.itemKey && !this.touched(t));
      let tab: Tab;
      if (found) {
        Object.assign(found, spec);
        tab = found;
        // 편집기에 서 있는 탭이면 새 문장을 먼저 싣는다 — 안 그러면 뒤의 activate 가 편집기에 남은 옛 문장을 되받아 덮는다.
        if (tab.id === this.activeId) this.writeEditor(tab);
      } else {
        tab = { id: ++this.seq, ...spec };
        this.tabs.push(tab);
      }
      arrived.push(tab);
      if (item.primary) target = tab;
    }
    // 성공한 항목이 없는 답은 마지막 항목에 선다(상자가 가는 자리와 같다).
    target = target || arrived[arrived.length - 1] || null;
    this.enforceCap(arrived);

    const active = this.active();
    // 보던 과정 탭이 이 항목 탭들로 바뀌었으면(lost) 그 자리에 선다 — 같은 자리가 모양을 바꾼 것이지 화면을 옮긴 것이 아니다.
    const moving = target && (activate || lost);
    if (moving && this.activate(target!.id, { auto: auto || !activate })) return;
    if (active && active.workflowId === workflowId && active.kind === 'answer') {
      // 서 있던 탭이 제자리에서 새 결과를 받았다.
      this.showBody(active);
    } else if (lost && this.activeId === null && !moving && Workspace.isSqlActive()) {
      // 옮겨 가기가 거절된 것은 볼 것이 없어진 것이 아니다 — 여기서 패널을 닫으면 도착이 화면을 옮긴다.
      this.showNothing();
    }
    this.render();
  },

  /**
   * 과정 SQL — 탭만 만들고 활성화하지 않는다. 진행 중엔 사용자가 채팅을 보고 있어서, 회차마다 오른쪽 화면이 바뀌면 앞 답변의
   * 표를 읽던 중에 그것을 뺏는다.
   *
   * @param kept Orchestrator 가 직접 돌린 SQL 인가. 답이 와도 걷지 않고, 제목에 질문을 쓴다. 행은 보관되지 않아 [실행] 으로 다시
   *        조회한다.
   */
  openStep({ sql, workflowId, question, kept = false }: { sql: string; workflowId: string; question?: string; kept?: boolean }):
    Tab | null {
    const text = formatSql((sql || '').trim());
    if (!text) return null;
    const mine = this.tabs.filter((t) => t.workflowId === workflowId && t.kind === 'step' && !!t.kept === kept);
    // 같은 문장을 두 번 걸지 않는다 — 재시도가 같은 문장을 다시 내는 경우가 있다.
    if (mine.some((t) => t.sql === text)) return null;
    const n = mine.length + 1;
    const base = kept ? shorten(question) : '';
    return this.open({
      kind: 'step',
      kept,
      title: !kept ? tn('chat_db.dbSqlTabs.step', n)
        : base ? tn('chat_db.dbSqlTabs.directSqlOf', base, n) : tn('chat_db.dbSqlTabs.directSql', n),
      heading: base ? tn('chat_db.dbSqlTabs.directSqlOf', oneLine(question), n) : '',
      tooltip: question || '',
      sql: text,
      result: null,
      workflowId: workflowId || '',
      set: turnSet(workflowId),
      source: null,
      owner: { kind: 'chat' },
      hint: kept ? t('chat_db.dbSqlTabs.directHint') : t('chat_db.dbSqlTabs.stepHint'),
      // 저장 창의 이름 초안이 읽는다(SidebarSavedSql.titleDraft).
      ...(kept ? { question: question || '' } : {}),
    }, { activate: false });
  },

  /**
   * 저장 SQL 을 자기 탭으로 연다 — 실행은 호출자가 편집기 경로로 한다(실행 경로는 하나다). 이미 열려 있는 저장물이면 어느 묶음에 있든 그
   * 자리로 간다(미리보기와 같은 규칙). 남이 올린 공유물이면 편집기가 읽기 전용으로 선다 — 고치는 것은 서버가 소유자에게만 열어 둔다.
   *
   * web_quvi 의 탭은 저장물의 좌표(소스)를 들었다 — quring 화면에는 소스가 없고, 저장물을 그 좌표에서 돌리는 것은 quvi-data 의
   * RunSavedSql 이다(DbSqlPane.run 이 편집기 문장이 저장물 그대로일 때 그 도구로 돌린다).
   */
  openSaved({ id, name, sql, readOnly = false, ownerName = '' }:
    { id: number; name: string; sql: string; readOnly?: boolean; ownerName?: string }): Tab {
    // 답의 탭을 저장하면 그 탭이 저장물의 자리가 되지만 답의 묶음에 남는다 — 묶음 하나만 보면 놓친다.
    const key = conversationKey();
    const found = this.tabs.find((t) => t.session === key && t.owner?.kind === 'saved' && t.owner.id === id);
    if (found) {
      this.activate(found.id);
      return found;
    }
    return this.open({
      kind: 'saved',
      title: shorten(name) || t('chat_db.dbSqlTabs.savedSql'),
      heading: oneLine(name),
      tooltip: name || '',
      sql: sql || '',
      savedSql: sql || '',
      result: null,
      workflowId: '',
      source: DbSources.activeId(),
      owner: { kind: 'saved', id },
      hint: '',
      readOnly: !!readOnly,
      readOnlyBadge: ownerName ? tn('chat_db.dbSqlTabs.sharedBadgeBy', ownerName) : t('chat_db.dbSqlTabs.sharedBadge'),
    });
  },

  /**
   * 활성 탭이 이름을 얻었다 — 액션 바의 저장이 부른다. 탭을 그 항목의 것으로 바꾸는 이유: 본문에 뜬 것은 그대로인데 주인만 목록으로
   * 넘어가면, 탭을 옮겼다 돌아왔을 때 목록의 선택 표시가 이 탭을 따라오지 않는다.
   */
  adoptSaved(id: number, name: string): void {
    const tab = this.active();
    if (!tab) {
      eventBus.emit('db:body-owner', { kind: 'saved', id });
      return;
    }
    tab.kind = 'saved';
    tab.owner = { kind: 'saved', id };
    tab.title = shorten(name) || tab.title;
    tab.heading = oneLine(name) || tab.heading;
    tab.tooltip = name || tab.tooltip;
    // 남의 공유물을 열어 두고 저장을 누른 경우 — 방금 만들어진 것은 내 저장물이라 잠글 이유가 사라진다.
    tab.readOnly = false;
    tab.readOnlyBadge = '';
    // 방금 저장됐다 — 닫아도 잃을 것이 없다. 편집기 문장을 먼저 되받아야 그 뒤의 편집만 다시 손댄 것이 된다.
    this.captureEditor();
    tab.savedSql = tab.sql;
    tab.dirty = false;
    tab.sqlChanged = false;
    DbSqlPane.setReadOnly(false);
    DbTableView.setTitle(this.labelOf(tab, { full: true }), tab.tooltip);
    this.emitOwner(tab);
    this.render();
  },

  /**
   * 저장물이 목록에서 지워졌다 — 그것을 든 탭은 이름을 떼고 "지운 Saved SQL" 인 손으로 연 질의가 된다. 닫지 않는 이유: 문장·결과가
   * 이제 그 탭에만 있고, 답의 탭을 저장해 얻은 자리면 닫는 것이 답의 결과까지 걷는다.
   */
  savedDeleted(id: number): void {
    // 닫은 탭도 다시 열리면 지운 것을 가리키지 않게 한다.
    const gone = [...this.tabs, ...ClosedTabs.all.flatMap((c) => c.sql ?? [])].filter((t) => t.owner?.kind === 'saved' && t.owner.id === id);
    if (gone.length === 0) return;
    for (const tab of gone) {
      const name = tab.tooltip || tab.title;
      tab.kind = 'query';
      tab.owner = { kind: 'adhoc' };
      tab.savedSql = undefined;
      tab.title = DbSqlPane.hidden ? t('chat_db.dbSqlTabs.deletedSavedData') : t('chat_db.dbSqlTabs.deletedSaved');
      tab.heading = '';
      tab.tooltip = tn('chat_db.dbSqlTabs.deletedSavedTooltip', name);
    }
    const active = this.active();
    if (active && gone.includes(active)) {
      DbTableView.setTitle(this.labelOf(active, { full: true }), active.tooltip);
      this.emitOwner(active);
    }
    this.render();
  },

  openBlank(): Tab {
    return this.open(this.adhocSpec('', {}), { focusEditor: true });
  },

  /** 사람이 편집기에서 직접 돌린(또는 돌릴) 문장의 탭 — 대화에도 목록에도 속하지 않는다. */
  adhocSpec(sql: string, { result = null, error = null, source = DbSources.activeId() }: Outcome = {}): Partial<Tab> {
    return {
      kind: 'query',
      title: tn('chat_db.dbSqlTabs.query', ++this.adhocSeq),
      tooltip: '',
      sql,
      result,
      error,
      workflowId: '',
      // 사람이 편집기에서 돌린 문장은 돌린 때 서 있던 소스의 것이다.
      source: source ?? null,
      owner: { kind: 'adhoc' },
      hint: '',
    };
  },

  /** @param focusEditor 편집기에 캐럿을 둘지. 사람이 만든 빈 탭에서만 참이다. */
  open(spec: Partial<Tab>, { activate = true, focusEditor = false, auto = false } = {}): Tab {
    this.captureEditor();
    // 묶음을 말하지 않은 탭(빈 편집기·미리보기·편집기에서 돌린 문장)은 사람이 연 것이다.
    const tab = { id: ++this.seq, dirty: false, error: null, set: MANUAL_SET, session: conversationKey(), ...spec } as Tab;
    this.tabs.push(tab);
    this.enforceCap([tab]);
    if (activate && Workspace.selectSql({ auto })) {
      this.activeId = tab.id;
      this.currentSet = tab.set;
      this.lastInSet.set(`${tab.session}|${tab.set}`, tab.id);
      this.applySource(tab);
      this.writeEditor(tab);
      if (focusEditor) DbSqlPane.focusEditor();
      DbSqlPane.setStatus(tab.hint || '');
      this.showBody(tab);
      this.emitOwner(tab);
    }
    this.render();
    return tab;
  },

  /**
   * @param auto 사람이 탭을 고른 것이 아니라 답이 도착해 옮겨 가는 경우.
   * @return 실제로 그 자리로 옮겨 갔는지.
   */
  activate(id: number, { auto = false } = {}): boolean {
    const tab = this.tabs.find((t) => t.id === id);
    if (!tab) return false;
    if (!Workspace.selectSql({ auto })) return false;
    // 이미 선 탭을 다시 골라도 되받는다 — 안 받으면 아래 writeEditor 가 탭이 들고 있던 옛 문장으로 편집기를 덮는다.
    this.captureEditor();
    this.activeId = id;
    this.currentSet = tab.set;
    this.lastInSet.set(`${tab.session}|${tab.set}`, id);
    this.applySource(tab);
    this.writeEditor(tab);
    DbSqlPane.setStatus(tab.hint || '');
    this.showBody(tab);
    this.emitOwner(tab);
    this.render();
    return true;
  },

  /** 이 탭의 SQL 이 접혀 있는가. 이 탭에서 아직 고르지 않았으면 대화의 답에서 온 탭만 사람의 설정을 따른다. */
  isFolded(tab: Tab): boolean {
    if (tab.sqlFolded != null) return tab.sqlFolded;
    // 볼 표가 없는 자리에서는 까닭과 [다시 실행]이 먼저 보여야 한다 — 편집기가 그 위를 차지하지 않게 접는다.
    if (tab.unread) return true;
    if (tab.kind !== 'answer') return false;
    return ChatState.answerSqlFolded;
  },

  applyFold(tab: Tab | null): void {
    this.folded = !!tab && this.isFolded(tab);
    notify();
  },

  /** 사람이 탭을 닫는다(✕·가운데 클릭). 손댄 탭이면 먼저 묻는다. @return 닫았는지. */
  async close(id: number): Promise<boolean> {
    const tab = this.tabs.find((t) => t.id === id);
    if (!tab) return false;
    if (tab.id === this.activeId) this.captureEditor();
    if (this.touched(tab) && !await confirmDialog(
      tn('chat_db.dbSqlTabs.closeEditedConfirm', this.titleOf(tab)), {
        title: t('chat_db.dbSqlTabs.closeEditedTitle'),
        confirmLabel: t('chat_db.dbSqlTabs.closeEdited'),
        danger: true,
      })) {
      return false;
    }
    const at = this.tabs.indexOf(tab);
    const wasOpen = Workspace.isOpen();
    this.remove(id);
    ClosedTabs.put({ sql: tab, at, withPanel: wasOpen && !Workspace.isOpen() });
    return true;
  },

  /** 닫은 탭을 있던 자리에 다시 세운다. 같은 항목·저장물의 탭이 이미 서 있으면 false. */
  reopen(tab: Tab, at: number): boolean {
    const stands = this.tabs.some((t) => t.session === tab.session && ((tab.itemKey !== undefined && t.itemKey === tab.itemKey)
      || (tab.owner?.kind === 'saved' && t.owner?.kind === 'saved' && t.owner.id === tab.owner.id)));
    if (stands || tab.session !== conversationKey()) return false;
    // 편집기는 닫은 id 의 것을 버린다. 탭은 그대로 쓴다 — 닫는 사이 끝난 읽기가 이것에 담긴다.
    tab.id = ++this.seq;
    this.tabs.splice(at, 0, tab);
    this.enforceCap([tab]);
    return this.activate(tab.id);
  },

  /** 탭의 자리를 줄에서 옆으로 옮긴다 — 끝에서는 그대로다. 접힌 중간 조회는 자기 답의 표와 함께 간다. */
  move(id: number, by: 1 | -1): void {
    const row = this.shownCells();
    let from = row.findIndex((cell) => ('mids' in cell ? cell.mids.some((m) => m.id === id) : cell.tab.id === id));
    if (from >= 0 && 'mids' in row[from]) from--;
    let to = from + by;
    if (row[to] && 'mids' in row[to]) to += by;
    const [a, b] = [row[from], row[to]];
    if (!a || !b || 'mids' in a || 'mids' in b) return;
    this.tabs = this.tabs.map((t) => (t === a.tab ? b.tab : t === b.tab ? a.tab : t));
    this.render();
  },

  /** 묻지 않고 닫는다 — 손댄 탭을 걸러 내는 것은 호출자의 몫이다. */
  remove(id: number): void {
    const tab = this.tabs.find((t) => t.id === id);
    if (!tab) return;
    const siblings = this.tabs.filter((t) => t.session === tab.session && t.set === tab.set);
    const at = siblings.indexOf(tab);
    const wasActive = this.activeId === id;
    if (wasActive) this.activeId = null; // 닫는 탭의 편집기 내용을 되받지 않는다
    this.tabs = this.tabs.filter((t) => t !== tab);
    DbSqlPane.forget(id);
    // 닫으면 같은 묶음의 왼쪽 탭으로 간다 — 오른쪽으로 가면 새 탭이 붙을 때마다 초점이 뒤로 밀린다.
    const next = siblings[at - 1] || siblings[at + 1] || null;
    if (wasActive && next) this.activate(next.id);
    else if (wasActive && tab.set === MANUAL_SET) {
      // 직접 연 데이터는 비어도 그 묶음이 선다 — [+] 로 다시 담는다.
      this.showEmpty();
      this.render();
    } else if (wasActive) {
      // 상자의 묶음을 다 닫았다 — 볼 것이 없는 데이터 패널은 닫는다.
      this.showNothing();
      this.render();
    } else {
      this.render();
    }
  },

  /**
   * 화면의 대화가 비워졌다(다른 대화·새 대화). 답이 세운 탭 중 손대지 않은 것은 버린다 — 그 대화를 다시 열면 답의 표로 다시 선다.
   * 사람이 연 탭(직접 연 데이터)은 그 대화에 묶인 채 남는다.
   *
   * @param reread 같은 대화를 다시 읽는가. 그러면 아무것도 버리지 않고 층·묶음·활성 탭도 그대로 둔다.
   */
  clear({ reread = false } = {}): void {
    if (reread) return;
    if (this.activeId !== null) this.captureEditor();
    const key = conversationKey();
    const gone = this.tabs.filter((t) => !this.touched(t) && (t.set !== MANUAL_SET
      || deletedConversations.has(t.session)
      || (t.session === NEW_CONVERSATION && key === NEW_CONVERSATION)));
    gone.forEach((t) => DbSqlPane.forget(t.id));
    this.tabs = this.tabs.filter((t) => !gone.includes(t));
    // 묻지 않고 떠난 대화의 손댄 답 탭과 지운 대화의 손댄 탭 — 그 묶음으로는 돌아올 길이 없어 지금 대화의 직접 연 데이터로 옮긴다.
    this.tabs.forEach((t) => {
      if (t.session !== key && (t.set !== MANUAL_SET || deletedConversations.has(t.session))) {
        t.set = MANUAL_SET;
        t.session = key;
      }
    });
    this.activeId = null;
    this.currentSet = null;
    DbSqlPane.setReadOnly(false);
    DbSqlPane.setRunnable(true);
    DbTableView.showQueryPlaceholder(emptyMessage());
    QueryBreakdown.clear();
    AppliedAccess.clear();
    Workspace.selectCanvas();
    this.render();
  },

  /** 대화를 떠나면 사라질 탭 중 손댄 것의 수 — 묻기 전에 물을 것이 있는지 본다. 편집기의 아직 되받지 않은 편집도 센다. */
  editedLostOnLeave(): number {
    const key = conversationKey();
    // 지운 대화는 남을 대화가 없다 — 그 탭은 다음 대화의 직접 연 데이터로 옮겨지고(clear) 묻지 않는다.
    if (deletedConversations.has(key)) return 0;
    const active = this.active();
    const typing = !!active && DbSqlPane.readSql() !== active.sql;
    return this.tabs.filter((t) => lostOnLeave(t, key) && (this.touched(t) || (typing && t === active))).length;
  },

  /** 다른 대화로 옮겨 가기 전에 — 떠나면 사라질 탭 중 손댄 것이 있으면 한 번 묻는다(몇 개인지 적어서). */
  async confirmLeave(): Promise<boolean> {
    this.captureEditor();
    const key = conversationKey();
    const edited = this.tabs.filter((t) => lostOnLeave(t, key) && this.touched(t)).length;
    if (edited === 0) return true;
    return confirmDialog(tn('chat_db.dbSqlTabs.leaveEditedConfirm', edited), {
      confirmLabel: t('chat_db.dbSqlTabs.leaveEdited'),
      cancelLabel: t('chat_db.dbSqlTabs.stayEdited'),
    });
  },

  /** 다른 대화로 옮겨 간다 — 떠나면 사라질 탭을 손댄 것까지 닫는다. confirmLeave 가 참일 때만 부른다. */
  leave(): void {
    const key = conversationKey();
    if (this.discard((t) => lostOnLeave(t, key))) this.currentSet = null;
    this.render();
  },

  /** 조건에 맞는 탭을 조용히 뺀다 — close 와 달리 옆 탭으로 옮겨 가지 않는다. @return 활성 탭이 빠졌는지. */
  discard(predicate: (t: Tab) => boolean): boolean {
    const gone = this.tabs.filter(predicate);
    if (gone.length === 0) return false;
    gone.forEach((t) => DbSqlPane.forget(t.id));
    this.tabs = this.tabs.filter((t) => !gone.includes(t));
    const lostActive = gone.some((t) => t.id === this.activeId);
    if (lostActive) this.activeId = null;
    return lostActive;
  },

  /** 「직접 연 데이터」 가 비었다 — 줄은 [+] 만, 본문은 안내 글. 데이터 패널은 그대로 선다. */
  showEmpty(): void {
    DbSqlPane.setReadOnly(false);
    DbSqlPane.setRunnable(true);
    DbTableView.showQueryPlaceholder(emptyMessage());
    QueryBreakdown.clear();
    AppliedAccess.clear();
  },

  /** 볼 자리가 없어졌다 — 데이터 패널을 걷는다. */
  showNothing(): void {
    this.applyFold(null);
    // 잠금은 탭에 붙어 있었다 — 그 탭이 없어지면 함께 풀린다.
    DbSqlPane.setReadOnly(false);
    DbSqlPane.setRunnable(true);
    DbTableView.showQueryPlaceholder(emptyMessage());
    QueryBreakdown.clear();
    AppliedAccess.clear();
    this.currentSet = null;
    Workspace.selectCanvas();
    // 데이터를 보던 패널이 볼 것을 잃었다 — 닫는다(다른 문이 연 것이 아니다).
    Workspace.close();
  },

  /** 본문을 다른 것이 가져갔다 — 활성 표시만 끈다. 탭은 버리지 않는다. */
  deactivate(): void {
    if (this.activeId === null) return;
    this.captureEditor();
    this.activeId = null;
    this.render();
  },

  /**
   * 편집기가 돌린 문장의 결말(표 또는 거부 사유)을 보낼 때의 활성 탭에 싣는다. 그때 활성 탭이 없었으면 새 탭이 그 자리가 된다.
   */
  captureOutcome(sql: string, { result = null, error = null }: Outcome = {}): void {
    const run = this.pendingRun || { tabId: this.activeId, source: DbSources.activeId() };
    this.pendingRun = null;
    const outcome = { result, error, source: run.source };
    // 기다리는 사이 사람이 다른 탭으로 옮겨 갔다 — 결말은 돌린 탭에 싣고, 지금 보는 자리는 뺏지 않는다.
    if (run.tabId !== this.activeId) {
      this.captureOutcomeAside(this.tabs.find((t) => t.id === run.tabId) || null, sql, outcome);
      return;
    }
    const tab = this.active();
    if (!tab) {
      this.open(this.adhocSpec(sql, outcome));
      return;
    }
    this.loadOutcome(tab, sql, outcome);
    this.showBody(tab);
    this.emitOwner(tab);
    this.render();
  },

  /** 돌린 탭이 지금 활성 탭이 아니다 — 결말을 그 탭에 싣되 화면은 그대로 둔다. */
  captureOutcomeAside(tab: Tab | null, sql: string, outcome: Outcome): void {
    if (!tab) {
      this.open(this.adhocSpec(sql, outcome), { activate: false });
      this.render();
      return;
    }
    // 보낸 뒤 고친 문장은 떠날 때 탭에 되받혔다 — 결말이 그것을 덮으면 돌아왔을 때 고친 것이 사라진다.
    const typed = tab.sql || '';
    this.loadOutcome(tab, sql, outcome);
    if (typed.trim() !== sql.trim()) {
      tab.sql = typed;
      tab.dirty = true;
    }
    this.render();
  },

  loadOutcome(tab: Tab, sql: string, { result = null, error = null }: Outcome = {}): void {
    // 문장이 달라졌는지는 탭을 덮기 전에 본다.
    const edited = this.sqlEdited(tab, sql);
    tab.sql = sql;
    tab.result = result;
    tab.error = error;
    // 실패한 까닭의 종류는 답이 낸 실패의 것이다 — 다시 돌린 결말에는 그 까닭이 없다.
    tab.failure = '';
    // 탭 이름의 행 수는 답이 센 것이었다 — 다시 돌린 결과의 것으로 바꾼다. 잘린 결과는 받은 행 수가 전체가 아니라 세지 않는다.
    tab.rows = result && !result.truncated && !result.hasMore ? (result.rows?.length ?? null) : null;
    // 다시 돌린 문장의 적용된 권한은 그 실행 결과가 말한다 — 답이 실어 온 것은 지금 규칙과 다를 수 있다.
    tab.accessRules = null;
    tab.dirty = false;
    tab.hint = '';
    // 다시 돌린 결과는 답의 결과가 아니다 — 이어 받기·내려받기가 가리킬 것이 없다.
    tab.notice = null;
    tab.unread = null;
    tab.fetchPage = null;
    tab.csvRef = null;
    tab.releaseRef = null;
    tab.more = false;
    // 답이 세운 탭에서 문장을 고쳐 다시 돌렸다 — 화면에 뜬 것이 더는 그 답이 아니므로 대화가 준 것을 버린다.
    if (edited) {
      tab.breakdown = null;
      tab.evidence = null;
      tab.sqlChanged = true;
    }
  },

  /**
   * 탭을 떠나기 전에 화면에 있는 것을 그 탭에 되받는다 — 편집기의 문장.
   */
  captureEditor(): void {
    const tab = this.active();
    if (!tab) return;
    const text = DbSqlPane.readSql();
    if (text === tab.sql) return;
    tab.sql = text;
    tab.dirty = true;
  },

  /** 이 탭이 선 소스를 활성으로 되맞춘다. showBody 보다 먼저 불러야 한다. 소스 없는 탭에서는 지금 값을 그대로 둔다. */
  applySource(tab: Tab): void {
    this.resolveSource(tab);
    if (tab?.source != null) DbSources.setActive(tab.source);
  },

  /** 항목 탭의 소스를 목록과 맞춘다 — 목록에 없는 소스는 없는 것으로 친다. */
  resolveSource(tab: Tab | null): void {
    if (!tab || tab.sourceId == null || tab.source != null) return;
    if (DbSources.byId(tab.sourceId)) tab.source = Number(tab.sourceId);
  },

  /** 이 탭의 문장을 DB 에서 다시 돌릴 수 있나 — 소스가 없는 답 항목은 돌릴 곳이 없다. */
  runnable(tab: Tab | null): boolean {
    if (!tab || tab.kind !== 'answer' || tab.rerunnable !== false) return true;
    this.resolveSource(tab);
    return tab.source != null;
  },

  /**
   * 탭 이름. 항목 탭은 질문 앞에 그 답의 보이는 항목 탭 중 어느 것인지를 붙인다(하나면 안 붙인다). 줄과 패널 머리에는 labelOf 가
   * 선다 — 이 이름은 여러 답의 탭을 함께 부르는 자리(닫기·떠나기 확인)의 것이라 질문을 싣는다.
   *
   * @param full 패널 머리 제목인가 — 질문을 다 싣고 폭이 모자랄 때만 CSS 가 줄인다.
   */
  titleOf(tab: Tab, { full = false } = {}): string {
    const base = (full && tab.heading) || tab.title;
    const role = this.roleOf(tab);
    if (role) return `${role} · ${base}`;
    const group = tab.loadName ? [] : this.answerGroup(tab);
    if (group.length < 2) return base;
    return `${group.indexOf(tab) + 1}/${group.length} · ${base}`;
  },

  /**
   * 줄과 패널 머리의 이름. 답의 표가 있는 답의 항목은 질문을 빼고 '답의 표'·'중간 조회 n' 만 선다. 질문은 툴팁에 남는다.
   * @param row 줄의 탭 라벨인가 — 답의 표에는 행 수를 붙인다.
   */
  labelOf(tab: Tab, { full = false, row = false } = {}): string {
    const role = this.roleOf(tab);
    if (!role) return this.titleOf(tab, { full });
    // 결과를 다시 받지 못한 탭의 행 수는 지금 볼 수 있는 표의 것이 아니다 — 그때의 행 수는 본문이 말한다.
    if (row && tab.primary && tab.rows != null && !tab.unread) {
      // 소스가 앞 행만 준 항목의 rows 는 받은 행 수라 전체 행 수로 말하지 않는다.
      const key = tab.stopped
        ? (tab.more ? 'chat_db.dbSqlTabs.stoppedTableRowsMore' : 'chat_db.dbSqlTabs.stoppedTableRows')
        : (tab.more ? 'chat_db.dbSqlTabs.answerTableRowsMore' : 'chat_db.dbSqlTabs.answerTableRows');
      return tn(key, tab.rows.toLocaleString());
    }
    return role;
  },

  /**
   * 답의 표가 있는 답에서 이 항목이 무엇인가('답의 표'·'중간 조회 n'). 가를 것이 없으면 null. 오류로 끝난 답에는 답의 표가 없다 —
   * 마지막 성공 항목은 '멈추기 전 조회' 이고, 항목이 그것 하나여도 이름을 단다. 가를 것이 있는지는 열린 탭이 아니라 답이 낸 항목으로
   * 본다.
   */
  roleOf(tab: Tab): string | null {
    if (tab.kind !== 'answer' || !tab.workflowId || tab.loadName) return null;
    const group = this.answerGroup(tab);
    const size = Math.max(group.length, tab.answerSize ?? 0);
    if (!(tab.answerPrimary || group.some((t) => t.primary)) || (size < 2 && !tab.stopped)) return null;
    if (tab.primary) return t(tab.stopped ? 'chat_db.dbSqlTabs.stoppedTable' : 'chat_db.dbSqlTabs.answerTable');
    return tn('chat_db.dbSqlTabs.midQuery', group.filter((t) => !t.primary).indexOf(tab) + 1);
  },

  /** 이 항목 탭과 같은 답의 항목 탭들 — 항목 번호 순. 항목 탭이 아니면 빈 목록이다. */
  answerGroup(tab: Tab): Tab[] {
    if (tab.kind !== 'answer' || !tab.workflowId) return [];
    return this.tabs.filter((t) => t.kind === 'answer' && t.workflowId === tab.workflowId && t.session === tab.session)
      .sort((a, b) => (a.index ?? 0) - (b.index ?? 0));
  },

  /** 줄의 칸 — 답의 표가 있는 답은 그 표 한 탭을 앞에 세우고 나머지 항목(중간 조회)은 그 바로 뒤 한 칸으로 접는다. */
  rowOf(tabs: Tab[]): RowCell[] {
    const midsOf = new Map<Tab, Tab[]>();
    // 고친 답의 표 곁에 같은 답이 다시 오면 답의 표가 둘이다 — 접은 칸은 앞의 것 뒤에 한 번만 선다.
    const answers = new Set<string>();
    for (const t of tabs) {
      if (!t.primary || !this.roleOf(t) || answers.has(t.workflowId)) continue;
      answers.add(t.workflowId);
      const mids = this.answerGroup(t).filter((m) => !m.primary && tabs.includes(m));
      if (mids.length) midsOf.set(t, mids);
    }
    const folded = new Set([...midsOf.values()].flat());
    const row: RowCell[] = [];
    for (const t of tabs) {
      if (folded.has(t)) continue;
      row.push({ tab: t });
      if (midsOf.has(t)) row.push({ mids: midsOf.get(t)! });
    }
    return row;
  },

  /** 넣은 문자열이 아니라 readSql 이 돌려주는 형태로 기록한다 — 넣은 쪽과 읽는 쪽이 갈리면 손대지 않은 탭이 매번 dirty 로 잡힌다. */
  writeEditor(tab: Tab): void {
    DbSqlPane.setSql(tab.sql || '', tab.id);
    tab.sql = DbSqlPane.readSql();
    DbSqlPane.setRunnable(this.runnable(tab));
    // 편집 가능 여부는 문장이 아니라 탭에 붙는다.
    DbSqlPane.setReadOnly(!!tab.readOnly, { badge: tab.readOnlyBadge || '' });
  },

  showBody(tab: Tab): void {
    this.applyFold(tab);
    // 권한 고지는 본문에 뜬 결과의 것이다 — 탭을 옮기면 함께 따라가고, 결과가 없는 자리에서는 사라진다.
    DbTableView.setNotices(tab.result?.accessNotices);
    QueryBreakdown.show(tab.breakdown || null);
    AppliedAccess.show(tab.result?.accessRules || tab.accessRules || null);
    if (tab.error) DbTableView.showQueryError(tab.error, tab.failure);
    else if (tab.unread) DbTableView.showQueryUnread(tab.unread.reason, tab.rows ?? null, !!tab.more);
    else if (tab.notice) DbTableView.showQueryPlaceholder(tab.notice);
    else if (tab.result) {
      DbTableView.showQueryResult(tab.result as ResultLike, tab.sql, {
        more: tab.fetchPage ? () => this.loadMoreRows(tab) : tab.result.cursor ? () => this.loadMoreCursor(tab) : null,
        ref: tab.csvRef || null,
        release: tab.releaseRef || null,
      });
    } else if (tab.fetchPage) {
      // 항목 행은 탭을 처음 열 때 받는다 — 답을 열 때마다 모든 항목을 받지 않는다.
      DbTableView.showQueryLoading();
      void this.loadFirstRows(tab);
    } else DbTableView.showQueryPlaceholder(t('chat_db.dbSqlTabs.notRun'));
    DbTableView.setTitle(this.labelOf(tab, { full: true }), tab.tooltip);
  },

  async loadFirstRows(tab: Tab): Promise<void> {
    if (tab.loading) return;
    tab.loading = true;
    // 받는 사이 탭이 다른 결과를 들 수 있다 — 그러면 이 page 는 그 결과의 것이 아니므로 버린다.
    const fetchPage = tab.fetchPage!;
    let page: QueryResult | undefined;
    let unread: Tab['unread'] = null;
    try {
      page = await fetchPage(0);
    } catch (error) {
      // 실패로 표시하지 않는다 — 이 항목이 실패한 것이 아니라 결과를 못 받아 온 것이다.
      // 데이터 서버의 거절만 사람에게 쓴 글이다 — 그 밖의 message 는 개발자용 영어라 싣지 않는다.
      unread = { reason: error instanceof TableError && error.code === 'table.refused' ? error.message : '' };
    }
    if (tab.fetchPage !== fetchPage) return;
    tab.loading = false;
    if (unread) tab.unread = unread;
    else tab.result = page!;
    if (!this.tabs.includes(tab)) return;
    if (tab.id === this.activeId) this.showBody(tab);
    this.render();
  },

  /** 받은 page 는 탭에 쌓는다 — 다른 탭에 다녀와도 받아 둔 행이 남는다. */
  async loadMoreRows(tab: Tab): Promise<{ rows: unknown[][]; hasMore: boolean }> {
    const fetchPage = tab.fetchPage!;
    const result = tab.result!;
    const page = await fetchPage(result.rows.length);
    const rows = page.rows || [];
    if (tab.fetchPage !== fetchPage || tab.result !== result) return { rows: [], hasMore: false };
    result.rows.push(...rows);
    result.hasMore = !!page.hasMore;
    return { rows, hasMore: result.hasMore };
  },

  /** 편집기에서 돌린 결과의 다음 쪽 — quvi-data 가 준 cursor 로 같은 문장을 다시 돌려 뒤의 행을 받는다. */
  async loadMoreCursor(tab: Tab): Promise<{ rows: unknown[][]; hasMore: boolean }> {
    const result = tab.result!;
    const sessionId = ChatState.currentSessionId;
    if (!sessionId || !result.cursor) return { rows: [], hasMore: false };
    // 다음 쪽도 quvi-data 가 조회로 받는다 — 첫 쪽의 목적은 이미 쓰였다. 고르지 않은 것은 끝까지 받은 것이 아니라서 까닭을 던져 표 아래에 세운다.
    if (InquiryPurpose.gatesSql() && !await InquiryPurpose.beforeSql('page')) {
      throw new Error(t('chat_db.dbTableView.purposeNotChosen'));
    }
    let page;
    try {
      page = await runSql(sessionId, { cursor: result.cursor }, tab.workflowId || undefined);
    } catch (error) {
      if (error instanceof DataError && error.code === 'inquiryPurpose.required') void InquiryPurpose.afterTurnError(true);
      throw new Error(error instanceof DataError ? error.message : t('chat_db.dbTableView.loadMoreFailed'));
    }
    if (tab.result !== result) return { rows: [], hasMore: false };
    const rows = page.rows || [];
    result.rows.push(...rows);
    result.cursor = page.cursor ?? null;
    result.hasMore = !!page.cursor;
    return { rows, hasMore: result.hasMore };
  },

  /** 목록이 이걸 보고 자기 선택 표시를 맞춘다. viaTab 은 우리 것이라는 표시. */
  emitOwner(tab: Tab): void {
    eventBus.emit('db:body-owner', { ...(tab.owner || { kind: 'adhoc' }), viaTab: tab.id });
  },

  /**
   * 상한을 넘기면 오래된 것부터 닫는다 — 지금 대화 안에서만 센다. 답의 묶음 하나는 한 칸이고 함께 닫힌다(누르면 답으로 다시 선다).
   * 활성 탭·방금 선 탭·손댄 탭이 든 칸은 닫지 않는다 — 남은 것이 그것뿐이면 상한을 넘긴 채 둔다.
   */
  enforceCap(arrived: Tab[] = []): void {
    let groups = this.capGroups();
    while (groups.length > MAX_TABS) {
      const victim = groups.find((g) => g.every((t) => t.id !== this.activeId && !arrived.includes(t) && !this.touched(t)));
      if (!victim) return;
      victim.forEach((t) => DbSqlPane.forget(t.id));
      this.tabs = this.tabs.filter((t) => !victim.includes(t));
      groups = this.capGroups();
    }
  },

  /** 상한이 세는 단위 — 지금 대화의 탭을 왼쪽부터, 답의 묶음은 하나로, 직접 연 데이터의 탭은 하나씩. */
  capGroups(): Tab[][] {
    const key = conversationKey();
    const groups: Tab[][] = [];
    const bySet = new Map<string, Tab[]>();
    for (const t of this.tabs) {
      if (t.session !== key) continue;
      if (t.set === MANUAL_SET) {
        groups.push([t]);
        continue;
      }
      let group = bySet.get(t.set);
      if (!group) {
        group = [];
        bySet.set(t.set, group);
        groups.push(group);
      }
      group.push(t);
    }
    return groups;
  },

  /** 줄에 설 칸 — 지금 묶음만. */
  shownCells(): RowCell[] {
    const shown = this.currentSet ? this.inSet() : [];
    return this.rowOf(shown);
  },

  /** 줄이 바뀌었다 — 화면이 다시 그리고, 대화 속 데이터 상자의 켜짐이 지금 묶음을 본다(ResultBoxes). */
  render(): void {
    const shown = this.currentSet ? this.inSet() : [];
    const turn = this.currentSet?.startsWith('turn:') ? this.currentSet.slice(5) : null;
    eventBus.emit('workspace:tabs-rendered', { count: shown.length, activeTurn: turn });
    notify();
  },

  /**
   * 줄 안에 캐럿이 있을 때 ←/→ 로 옆 칸에 선다. 세는 자리는 캐럿이 선 자리다. 곁쇠를 낀 ←/→ 는 넘긴다: Alt+← 는 브라우저의
   * 뒤로 가기다.
   *
   * @param tabEls 줄의 칸들(왼쪽부터), @param add [+] — 줄의 한 칸이다.
   */
  onArrowKey(e: KeyboardEvent | { key: string; altKey: boolean; ctrlKey: boolean; metaKey: boolean; shiftKey: boolean; preventDefault(): void },
    tabEls: HTMLElement[], add: HTMLElement | null): void {
    if (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight') return;
    if (e.altKey || e.ctrlKey || e.metaKey || e.shiftKey) return;
    const ring = add ? [...tabEls, add] : tabEls;
    const from = ring.indexOf(document.activeElement as HTMLElement);
    const anchor = from >= 0 ? from : tabEls.findIndex((el) => el.classList.contains('active'));
    if (anchor < 0) return;

    e.preventDefault();
    const to = anchor + (e.key === 'ArrowLeft' ? -1 : 1);
    // 양 끝에서 돌아 감지 않는다 — 마지막에서 누른 → 가 맨 앞으로 튀면 어디에 섰는지 놓친다.
    if (to < 0 || to >= ring.length) return;
    // [+] 에는 고를 것이 없다 — 캐럿만 선다. 탭은 서는 것이 곧 고르는 것이다.
    if (to >= tabEls.length) {
      ring[to].focus();
      return;
    }
    // Canvas 탭은 이 모듈의 것이 아니다 — 누른 것과 같다.
    if (ring[to].dataset.canvasTab !== undefined) {
      ring[to].focus();
      ring[to].click();
      return;
    }
    this.activate(Number(ring[to].dataset.tabId));
    this.focusActive = from >= 0;
  },

  /** 화살표로 옮겨 간 뒤 캐럿을 새 활성 칸으로 옮길지 — 줄을 다시 그린 화면이 읽고 지운다. */
  focusActive: false,

  /** 중간 조회를 접은 칸의 메뉴 — 그 항목들과, 접힌 항목을 다 닫는 줄. */
  openMidsMenu(rect: { left: number; bottom: number }, mids: Tab[]): void {
    this.midsMenu = {
      x: rect.left,
      y: rect.bottom + 4,
      items: [
        ...mids.map((tab) => ({
          // 실패한 항목에는 까닭의 종류를 단다 — 접힌 채로는 어느 조회가 왜 안 돌았는지 열어 보기 전에 가려지지 않는다.
          label: tab.error && tab.failure ? `${this.labelOf(tab)} · ${tab.failure}` : this.labelOf(tab),
          radio: true,
          checked: tab.id === this.activeId,
          action: () => { this.activate(tab.id); },
        })),
        { separator: true as const },
        // 접힌 항목을 다 닫는다(손댄 것은 하나씩 묻는다) — 닫아도 답의 상자를 누르면 다시 선다.
        { label: t('chat_db.dbSqlTabs.closeMidQueries'), icon: 'x', action: () => { void this.closeAll(mids.map((m) => m.id)); } },
      ],
    };
    notify();
  },

  closeMidsMenu(): void {
    this.midsMenu = null;
    notify();
  },

  /** 하나씩 닫는다 — 손댄 탭에서 닫지 않기를 고르면 거기서 멈춘다. */
  async closeAll(ids: number[]): Promise<void> {
    for (const id of ids) {
      if (!await this.close(id)) return;
    }
  },

  /** 시험이 처음 상태로 되돌린다. */
  reset(): void {
    deletedConversations.clear();
    this.tabs = [];
    this.activeId = null;
    this.currentSet = null;
    this.lastInSet = new Map();
    this.seq = 0;
    this.adhocSeq = 0;
    this.pendingRun = null;
    this.folded = false;
    this.midsMenu = null;
  },
};

/** 탭 라벨은 한 줄에 여럿이 서야 한다 — 폭은 CSS 가 잡고, 여기선 말도 안 되게 긴 것만 자른다. */
function shorten(text: string | undefined): string {
  const trimmed = oneLine(text);
  return trimmed.length > 24 ? `${trimmed.slice(0, 24)}…` : trimmed;
}

/** 패널 머리 제목 — 자르지 않고 한 줄로만 편다. */
function oneLine(text: string | undefined): string {
  return (text || '').trim().replace(/\s+/g, ' ');
}

/** 그 소스의 종류 — 자동완성 카탈로그를 받아 둔 소스만 안다. 모르면 null 이고 formatter 는 일반 SQL 로 읽는다. */
function dbTypeOf(source: number | null): string | null {
  return source == null ? null : SqlCatalog.peek(source)?.dbType || null;
}

/** 한 답 안에서 항목을 가르는 값. 한 답의 항목이 여러 turn 에서 올 수 있어 번호만으로는 겹친다. */
function itemKey(item: ItemSpec): string {
  return `${item.workflowId || ''}:${item.index ?? 'legacy'}`;
}
