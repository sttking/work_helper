// web_quvi chat-js/chat/db-sql-pane.js 를 옮긴 것 — 「SQL & 데이터」 칸의 SQL 편집기.
//
// 실행할 수 있는 것은 단일 SELECT 조회뿐이다. 그 판정은 전부 quvi-data 가 한다 — 여기서 문법을 흉내내 미리 막지 않는다: 두 판정이
// 갈리면 "여기선 되는데 서버가 거부" 하는 쿼리가 생기고, 그때 사용자가 보는 사유가 어느 쪽 것인지 알 수 없다. 빈 입력만 거른다.
//
// 여기가 갖는 것은 편집기 하나다 — 글자, 실행 요청, 상태줄. 그 글자가 어느 질의의 것인지(탭)와 결과가 어디 뜨는지(본문)는
// SqlTabs 소관이라 실행 결과를 직접 그리지 않고 `db:query-ran` 으로 넘긴다.
//
// 편집기는 두 겹이다. 처음엔 글자만 받는 칸이 서 있고, 처음 쓰일 때 Monaco 를 뒤에서 실어 준비되면 조용히 갈아 끼운다.
// Monaco 는 인스턴스 하나에 탭마다 문서(model)를 둔다 — 탭마다 undo 기록과 커서·스크롤 자리가 남는다.
import { t, currentLang } from '../../i18n';
import { tn } from '../data/breakdown';
import { loadMonaco } from '../../libs';
import { DataError, runSql, screenCall, type SqlPage } from './data-api';
import { showAlert } from '../../components/Toast';
import { onSize } from '../../screen/size';
import { DbSources } from './db-sources';
import { SqlCompletion } from './db-sql-completion';
import { THEME, defineTheme, markMonacoUsed } from './db-sql-monaco';
import { eventBus } from './event-bus';
import { InquiryPurpose } from './inquiry-purpose';
import { ChatState } from './state';
import { notify } from './store';
import type { GridColumn } from '../data/result-page';
import { ROLE } from './tool-roles';

const NUMBER_FORMAT = new Intl.NumberFormat(typeof document === 'undefined' ? 'en' : currentLang());

/** 탭 없이 편집기에 문장이 설 때(탭이 키를 안 줄 때)의 문서 자리. */
const DEFAULT_KEY = '__default';
/** 입력이 이만큼 멈추면 문장에 등장한 테이블의 컬럼을 미리 받는다. */
const WARM_DELAY_MS = 400;

/**
 * 워커가 필요한 기능과 SQL 에 쓸모없는 장식은 끈다 — 입력 한 번에 도는 일을 줄이는 것이 목적이다. `automaticLayout` 은 주기적으로
 * 크기를 재므로 끄고 ResizeObserver 로 대신한다. `fixedOverflowWidgets` 가 필요한 이유: pane 이 overflow: hidden 이라 후보 목록이
 * pane 밖으로 나가면 잘린다.
 */
export const EDITOR_OPTIONS = {
  automaticLayout: false,
  minimap: { enabled: false },
  lineNumbersMinChars: 3,
  lineDecorationsWidth: 6,
  glyphMargin: false,
  folding: false,
  scrollBeyondLastLine: false,
  wordWrap: 'on',
  renderLineHighlight: 'line',
  occurrencesHighlight: 'off',
  selectionHighlight: false,
  links: false,
  codeLens: false,
  lightbulb: { enabled: 'off' },
  stickyScroll: { enabled: false },
  guides: { indentation: false },
  renderWhitespace: 'none',
  unicodeHighlight: { ambiguousCharacters: false, invisibleCharacters: false },
  'semanticHighlighting.enabled': false,
  overviewRulerLanes: 0,
  hideCursorInOverviewRuler: true,
  // 문서 속 단어 추천은 워커에서 돈다 — 후보는 카탈로그가 준다.
  wordBasedSuggestions: 'off',
  quickSuggestions: { other: true, comments: false, strings: true },
  quickSuggestionsDelay: 80,
  suggestOnTriggerCharacters: true,
  tabCompletion: 'on',
  suggest: { showWords: false, showStatusBar: false, preview: false, filterGraceful: true, localityBonus: false },
  hover: { delay: 400 },
  fixedOverflowWidgets: true,
  scrollbar: { verticalScrollbarSize: 10, horizontalScrollbarSize: 10, alwaysConsumeMouseWheel: false },
  padding: { top: 6, bottom: 6 },
};

/** 실행 전에 바꾼 것들 → 상태줄 툴팁. 감추면 사용자가 쓴 것과 결과가 어긋났을 때 짚을 데가 없다. */
function describeRewrites(names: ResolvedName[]): string {
  if (names.length === 0) return '';
  return [t('chat_db.dbSqlPane.rewriteTitle'), ...names.map((n) => `  ${n.from} → ${n.to}`)].join('\n');
}

export interface ResolvedName {
  kind?: string;
  from: string;
  to: string;
}

/** 편집기에서 돌린 결과 — 본문(DbTableView)이 그린다. `cursor` 가 있으면 뒤에 행이 더 있다. */
export interface QueryResult {
  columns: GridColumn[];
  rows: unknown[][];
  hasMore?: boolean;
  cursor?: string | null;
  totalRows?: number | null;
  truncated?: boolean;
  resolvedNames?: ResolvedName[];
  accessNotices?: string[];
  accessRules?: null;
}

// quvi-data 의 ExecuteSql 은 열 형을 싣지 않는다 — 받은 값이 모두 수인 열만 수량 칸으로 세운다(빈 값은 건너뛴다). 쉼표는 찍지
// 않는다: 편집기 결과는 물리 값이라 ID·연도 칸도 수로 온다(web_quvi 와 같은 까닭).
export function sqlColumns(page: Pick<SqlPage, 'columns' | 'rows'>): GridColumn[] {
  return (page.columns || []).map((c, i) => {
    const values = (page.rows || []).map((row) => row[i]).filter((v) => v !== null && v !== undefined);
    const typed = /^(integer|number|decimal|numeric|double|float|real|bigint|smallint|int)/i.test(c.type || '');
    return {
      name: c.name,
      dataType: c.type || '',
      numeric: typed || (values.length > 0 && values.every((v) => typeof v === 'number')),
      groupDigits: false,
      comment: '',
    };
  });
}

/** RunSavedSql 의 답 — 돌았으면 편집기 실행의 모양, 아니면 돌리지 않은 까닭. */
interface SavedRun {
  ran: boolean;
  notRun?: 'sourceGone' | 'sourceUnknown';
  savedOn?: number;
  columns?: { name: string; dataType?: string; numeric?: boolean; comment?: string | null }[];
  rows?: unknown[][];
  truncated?: boolean;
  accessNotices?: string[];
  resolvedNames?: ResolvedName[];
}

export function toQueryResult(page: SqlPage & { resolvedNames?: ResolvedName[] }): QueryResult {
  return {
    columns: sqlColumns(page),
    rows: page.rows || [],
    hasMore: !!page.cursor,
    cursor: page.cursor ?? null,
    totalRows: null,
    resolvedNames: page.resolvedNames || [],
  };
}

/* eslint-disable @typescript-eslint/no-explicit-any -- Monaco 는 AMD 로 실리는 전역이라 형이 없다 */
type Monaco = any;
type Editor = any;
type Model = any;
/* eslint-enable @typescript-eslint/no-explicit-any */

interface Elements {
  pane: HTMLElement | null;
  input: HTMLElement | null;
  fallback: HTMLElement | null;
  monacoHost: HTMLElement | null;
}

export const DbSqlPane = {
  running: false,
  /** SQL 을 감췄나(sqlEditor 하한선 아래). 참이면 편집기도, 그것을 다루는 버튼도 화면에 없다. */
  hidden: true,
  /** 지금 탭의 문장을 고칠 수 있나. */
  readOnly: false,
  readOnlyBadge: '',
  readOnlyDetail: '',
  /** 지금 탭의 문장을 DB 에서 다시 돌릴 수 있나. 다시 돌릴 수 없는 답 항목에서 거짓이 된다. */
  runnable: true,
  status: '',
  statusError: false,
  statusTooltip: '',
  /** Monaco 가 비었을 때 겹쳐 그리는 안내를 보이나. */
  placeholderShown: false,
  placeholderLeft: 0,
  /** 갈아 낀 Monaco. 싣기 전·실패 시 null 이고, 그동안은 맨 칸이 편집기다. */
  editor: null as Editor | null,
  monaco: null as Monaco | null,
  mounting: null as Promise<void> | null,
  models: new Map<string, Model>(),
  viewStates: new Map<string, unknown>(),
  currentKey: null as string | null,
  /** 닫혔지만 아직 편집기에 서 있어 버리지 못한 문서 — 다른 문서로 바뀌는 순간 버린다. */
  forgotten: new Set<string>(),
  warmTimer: 0 as ReturnType<typeof setTimeout> | 0,
  /** 편집기 맨 칸에 쓴 글 — 화면이 서기 전(시험·패널이 닫힌 채 선 탭)에도 탭의 문장을 들고 있는다. */
  text: '',
  /** 실행이 감사에 남길 Workflow — 지금 탭이 선 답. 탭 줄이 준다. */
  workflowOf: (() => undefined) as () => string | undefined,
  /** 지금 탭이 연 저장물과 그것이 든 문장 — 탭 줄이 준다. 저장물 탭이 아니면 null. */
  savedOf: (() => null) as () => { id: number; sql: string } | null,
  els: { pane: null, input: null, fallback: null, monacoHost: null } as Elements,
  resizeObserver: null as ResizeObserver | null,
  sizeEnds: null as (() => void) | null,

  /** 화면이 편집기 자리를 그렸다(또는 걷었다). */
  attach(els: Elements): void {
    this.els = els;
    if (els.input) {
      els.input.textContent = this.text;
      this.highlight();
    }
    if (!els.monacoHost && this.editor) {
      // 자리가 걷혔다 — 편집기는 그 DOM 과 함께 버리고, 문서(model)는 남겨 다시 그릴 때 이어 쓴다.
      this.text = this.readSql();
      this.editor.dispose();
      this.editor = null;
      this.resizeObserver?.disconnect();
      this.resizeObserver = null;
      this.sizeEnds?.();
    }
  },

  /** 정책이 정해졌다 — 무엇을 감출지는 자기 표면의 값이 정한다. */
  init(): void {
    this.offPolicy?.();
    this.offPolicy = eventBus.on('ui:surface-policy', () => this.setHidden(!ChatState.policy.sqlEditor));
    this.setHidden(!ChatState.policy.sqlEditor);
  },

  offPolicy: null as (() => void) | null,

  /**
   * 하한선 아래에서 이 pane 이 하는 일. 감추는 것은 편집기 하나가 아니라 SQL 을 보는 길 전부다 — 편집기 pane, 그것을 실행하는 버튼,
   * 과정 탭·빈 편집기 항목·탭 툴팁의 문장. 편집기 pane 은 `hidden` 으로만 둔다 — 탭이 자기 문장을 그 안에 싣고 꺼내 쓴다.
   */
  setHidden(hidden: boolean): void {
    this.hidden = !!hidden;
    // 감춘 채로 탭이 섰으면 그때 싣지 않았다 — 드러나는 지금이 그 순간이다.
    if (!this.hidden && this.currentKey != null) this.ensureEditor();
    notify();
  },

  setRunnable(runnable: boolean): void {
    this.runnable = !!runnable;
    notify();
  },

  /** Monaco 를 싣고 갈아 낀다. 여러 번 불려도 한 번만 돈다. */
  ensureEditor(): void {
    if (this.editor || this.mounting || this.hidden || !this.els.monacoHost) return;
    this.mounting = loadMonaco()
      .then((monaco) => this.mountEditor(monaco))
      .catch((error) => console.warn('Monaco failed to load; keeping the plain editor:', error))
      .finally(() => { this.mounting = null; });
  },

  mountEditor(monaco: Monaco): void {
    const host = this.els.monacoHost;
    const input = this.els.input;
    if (!host || this.editor) return;
    const hadFocus = typeof document !== 'undefined' && document.activeElement === input;

    this.monaco = monaco;
    defineTheme(monaco);
    if (this.currentKey == null) this.currentKey = DEFAULT_KEY;
    // 싣는 동안 옛 편집기에 친 글자가 새 편집기의 첫 문서가 된다.
    const model = this.modelFor(this.currentKey, this.readFallback());
    const styles = getComputedStyle(host);
    host.hidden = false;
    this.editor = monaco.editor.create(host, {
      ...EDITOR_OPTIONS,
      model,
      theme: THEME,
      fontFamily: styles.fontFamily,
      fontSize: parseFloat(styles.fontSize) || 13,
      readOnly: this.readOnly,
      readOnlyMessage: { value: t('chat_db.dbSqlPane.readOnly') },
    });
    if (this.els.fallback) this.els.fallback.hidden = true;

    this.editor.addAction({
      id: 'quvi.sql.run',
      label: t('chat_db.dbSqlPane.runSql'),
      // Ctrl+Enter / Cmd+Enter 로 실행 — Monaco 기본 동작(아래에 줄 넣기)을 덮는다.
      keybindings: [monaco.KeyMod.CtrlCmd | monaco.KeyCode.Enter],
      run: () => this.run(),
    });
    this.editor.onDidChangeModelContent(() => {
      this.updatePlaceholder();
      this.scheduleWarm();
    });
    this.editor.onDidChangeModel(() => this.updatePlaceholder());
    this.observeSize(host);

    SqlCompletion.register(monaco);
    SqlCompletion.preload();
    markMonacoUsed();
    this.updatePlaceholder();
    this.scheduleWarm();

    if (hadFocus) {
      this.editor.focus();
      this.editor.setPosition(model.getPositionAt(model.getValueLength()));
    }
  },

  /** 크기가 바뀔 때만 다시 배치한다 — 손잡이를 끄는 동안에는 이벤트가 프레임보다 잦아 한 프레임에 한 번으로 묶는다. */
  observeSize(host: HTMLElement): void {
    if (typeof ResizeObserver === 'undefined') return;
    let frame = 0;
    this.sizeEnds = onSize(() => this.editor?.updateOptions({ fontSize: parseFloat(getComputedStyle(host).fontSize) || 13 }));
    this.resizeObserver = new ResizeObserver(() => {
      if (frame) return;
      frame = requestAnimationFrame(() => {
        frame = 0;
        this.editor?.layout();
      });
    });
    this.resizeObserver.observe(host);
  },

  scheduleWarm(): void {
    clearTimeout(this.warmTimer);
    this.warmTimer = setTimeout(() => {
      if (this.editor) SqlCompletion.warm(this.editor.getValue());
    }, WARM_DELAY_MS);
  },

  /** Monaco 에는 placeholder 가 없다 — 빈 문서일 때만 안내를 겹쳐 그린다. */
  updatePlaceholder(): void {
    const model = this.editor?.getModel();
    if (!model) return;
    this.placeholderShown = model.getValueLength() === 0;
    if (this.placeholderShown) this.placeholderLeft = this.editor.getLayoutInfo().contentLeft;
    notify();
  },

  /**
   * 탭의 문서. 문장이 편집기 밖에서 바뀌었으면 문서를 그 문장으로 갈아 쓴다 — undo 기록보다 탭이 가리키는 문장이 우선이다. 비교는
   * 앞뒤 공백을 무시한다: 탭은 readSql 이 다듬은 문장을 들고 있어서, 그대로 비교하면 끝 줄바꿈 하나로 기록이 날아간다.
   */
  modelFor(key: string, sql: string): Model {
    let model = this.models.get(key);
    if (!model || model.isDisposed()) {
      model = this.monaco.editor.createModel(sql, 'sql');
      this.models.set(key, model);
    } else if (model.getValue().trim() !== sql.trim()) {
      model.setValue(sql);
    }
    return model;
  },

  /** 탭이 닫혔다 — 그 문서를 버린다. 지금 편집기에 서 있으면 다른 문서로 바뀔 때 버린다. */
  forget(key: string | number): void {
    const k = String(key);
    if (k === this.currentKey) {
      this.forgotten.add(k);
      return;
    }
    this.disposeModel(k);
  },

  disposeModel(key: string): void {
    this.models.get(key)?.dispose();
    this.models.delete(key);
    this.viewStates.delete(key);
    this.forgotten.delete(key);
  },

  /**
   * 편집을 막고 그 이유를 배지로 알린다. 실행은 그대로 열어 둔다. 이 상태는 탭마다 다르다 — 켜고 끄는 자리가 탭을 편집기에 싣는
   * 곳(SqlTabs.writeEditor) 하나여야 한다.
   */
  setReadOnly(readOnly: boolean, { badge = '', detail = '' }: { badge?: string; detail?: string } = {}): void {
    this.readOnly = !!readOnly;
    if (this.els.input) this.els.input.contentEditable = this.readOnly ? 'false' : 'true';
    this.editor?.updateOptions({ readOnly: this.readOnly });
    this.readOnlyBadge = badge;
    this.readOnlyDetail = detail;
    notify();
  },

  /** 캐럿을 편집기에 둔다. 사람이 빈 탭을 연 경우에만 부른다. */
  focusEditor(): void {
    if (this.hidden || this.readOnly) return;
    if (this.editor) this.editor.focus();
    else this.els.input?.focus();
  },

  /** 편집 중인 SQL 원문. */
  readSql(): string {
    if (this.editor) return this.editor.getValue().trim();
    return this.readFallback().trim();
  },

  readFallback(): string {
    const input = this.els.input;
    if (!input) return this.text;
    // innerText 는 렌더된 개행을 그대로 준다. nbsp 치환은 contenteditable 이 연속 공백을 nbsp 로 굳히기 때문이다.
    return ((input as HTMLElement).innerText ?? input.textContent ?? '').replace(/ /g, ' ');
  },

  /**
   * 활성 탭의 문장을 편집기에 세운다. 이 pane 이 처음 쓰이는 순간이기도 해서 Monaco 를 여기서 싣기 시작한다.
   *
   * @param key 문장의 주인(탭 id). 같은 키로 다시 부르면 그 탭의 undo 기록·커서 자리가 이어진다.
   */
  setSql(sql: string, key: string | number = DEFAULT_KEY): void {
    const k = String(key);
    if (!this.editor) {
      this.currentKey = k;
      this.text = sql;
      const input = this.els.input;
      if (!input) return;
      input.textContent = sql;
      this.highlight();
      if (!this.hidden) this.ensureEditor();
      return;
    }
    const previousKey = this.currentKey;
    if (previousKey !== k && this.editor.getModel()) {
      this.viewStates.set(previousKey ?? DEFAULT_KEY, this.editor.saveViewState());
    }
    const model = this.modelFor(k, sql);
    if (this.editor.getModel() !== model) {
      this.editor.setModel(model);
      const state = this.viewStates.get(k);
      if (state) this.editor.restoreViewState(state);
    }
    this.currentKey = k;
    if (previousKey !== null && previousKey !== k && this.forgotten.has(previousKey)) this.disposeModel(previousKey);
  },

  /** 맨 칸에 친 글을 들고 있는다 — 칸이 다시 그려져도 남게. */
  typed(): void {
    this.text = this.readFallback();
  },

  highlight(): void {
    const input = this.els.input;
    const hljs = (window as unknown as { hljs?: { highlightElement(el: HTMLElement): void } }).hljs;
    if (!input || !hljs) return;
    input.removeAttribute('data-highlighted');
    try {
      hljs.highlightElement(input);
    } catch (e) {
      // 색이 안 칠해지는 것으로 편집이 막히면 안 된다 — 원문 그대로 둔다.
      console.warn('SQL highlighting failed:', e);
    }
  },

  /**
   * 결과는 `db:query-ran`, 거부 사유는 `db:query-failed` 로 나간다 — 받는 쪽(SqlTabs)이 보낼 때(`db:query-started`)의 활성 탭에
   * 싣는다. 상태줄에 남는 것은 성공했을 때의 행 수·바꾼 이름뿐이다: 실패 사유를 여기 흘리면 표를 보던 눈에서 멀다.
   */
  async run(): Promise<void> {
    if (this.running || !this.runnable) return;
    const sql = this.readSql();
    if (!sql) {
      // 실행 전 걸러낸 것 — 본문에 띄우면 보고 있던 표를 빈 편집기가 지운다.
      this.setStatus(t('chat_db.dbSqlPane.enterSql'), true);
      return;
    }
    const sessionId = ChatState.currentSessionId;
    if (!sessionId) return;
    // 저장물을 고치지 않고 돌리면 저장물이 박은 좌표에서 돈다(CR-I21) — 그 좌표는 quvi-data 가 저장물에서 읽는다. 고친 문장은 사람의
    // 새 문장이라 편집기의 길(ExecuteSql)로 간다.
    const saved = this.savedOf();
    const savedRun = !!saved && saved.sql.trim() === sql.trim();
    // 편집기의 새 문장은 quvi-data 가 조회로 받는다 — 조회마다 고르는 Universe 면 돌리기 전에 목적을 고른다(질문을 보낼 때와 같다).
    if (!savedRun && InquiryPurpose.gatesSql() && !await InquiryPurpose.beforeSql()) return;

    this.setRunning(true);
    this.setStatus(t('chat_db.dbSqlPane.running'));
    // 결말이 실릴 자리는 보내는 지금 정해진다 — 기다리는 동안 탭 줄은 열려 있어 사람이 다른 탭으로 옮겨 갈 수 있다.
    eventBus.emit('db:query-started');
    try {
      if (savedRun) {
        await this.runSaved(sessionId, saved!.id, sql);
        return;
      }
      const page = await runSql(sessionId, { sql }, this.workflowOf());
      const result = toQueryResult(page);
      eventBus.emit('db:query-ran', { sql, result });
      const parts = [tn('chat_db.dbSqlPane.rows', NUMBER_FORMAT.format(result.rows.length))];
      const names = result.resolvedNames || [];
      if (names.length > 0) parts.push(tn('chat_db.dbSqlPane.namesRewritten', names.length));
      this.setStatus(parts.join(' · '), false, describeRewrites(names));
    } catch (error) {
      // SELECT 만 받는 거부·권한 거부·문법 오류는 장애가 아니라 서버가 의도한 응답이다 — 사유를 그대로 보여준다.
      this.fail(sql, error instanceof DataError ? error.message : t('chat_db.dbSqlPane.runFailed'));
      // 목적이 없어 quvi-data 가 받지 않았다(목적을 고른 뒤 운영자가 바꿨거나 agent 가 든 목적을 잃은 때) — 턴의 거절처럼 목적 창을 연다.
      if (error instanceof DataError && error.code === 'inquiryPurpose.required') void InquiryPurpose.afterTurnError(true);
    } finally {
      this.setRunning(false);
    }
  },

  /** 저장물을 그 좌표에서 — 좌표가 이 Universe 에 없거나 정할 수 없으면 quvi-data 가 돌리지 않고 그 까닭을 준다. */
  async runSaved(sessionId: string, id: number, sql: string): Promise<void> {
    const outcome = await screenCall<SavedRun>(sessionId, ROLE.savedSqlRun, { id }, this.workflowOf());
    const run = outcome.result;
    if (!run || !run.ran) {
      // 탭은 서 있되 돌리지 않는다 — 다른 소스로 내려가면 같은 저장물이 여는 사람마다 다른 DB 에서 돈다.
      const message = run?.notRun === 'sourceGone' ? tn('chat_db.sidebarSavedSql.sourceGone', DbSources.labelOf(run.savedOn))
        : t('chat_db.sidebarSavedSql.sourceUnknown');
      showAlert(message, 'error');
      this.fail(sql, message);
      return;
    }
    const result: QueryResult = {
      columns: (run.columns || []).map((c) => ({ name: c.name, dataType: c.dataType || '', numeric: !!c.numeric,
        groupDigits: false, comment: c.comment || '' })),
      rows: run.rows || [],
      hasMore: false,
      cursor: null,
      totalRows: null,
      truncated: !!run.truncated,
      resolvedNames: run.resolvedNames || [],
      accessNotices: run.accessNotices || [],
    };
    eventBus.emit('db:query-ran', { sql, result });
    const parts = [tn('chat_db.dbSqlPane.rows', NUMBER_FORMAT.format(result.rows.length))];
    const names = result.resolvedNames || [];
    if (names.length > 0) parts.push(tn('chat_db.dbSqlPane.namesRewritten', names.length));
    this.setStatus(parts.join(' · '), false, describeRewrites(names));
  },

  fail(sql: string, message: string): void {
    this.setStatus('');
    eventBus.emit('db:query-failed', { sql, message });
  },

  /** @param tooltip 한 줄에 다 못 적는 상세. 없으면 지운다 — 남겨 두면 앞 실행의 설명이 이번 실행의 것으로 읽힌다. */
  setStatus(message: string, isError = false, tooltip = ''): void {
    this.status = message;
    this.statusError = isError;
    this.statusTooltip = tooltip;
    notify();
  },

  setRunning(running: boolean): void {
    this.running = running;
    notify();
  },

  /** 시험이 처음 상태로 되돌린다. */
  reset(): void {
    this.hidden = true;
    this.running = false;
    this.readOnly = false;
    this.readOnlyBadge = '';
    this.runnable = true;
    this.status = '';
    this.text = '';
    this.currentKey = null;
    this.editor = null;
    this.models.clear();
    this.els = { pane: null, input: null, fallback: null, monacoHost: null };
  },
};
