// web_quvi chat-js/chat/db-table-view.js 를 옮긴 것 — 「SQL & 데이터」 본문의 표.
//
// 본문에는 SQL 결과(편집기에서 돌린 것, 저장 SQL, 답의 항목)가 뜬다. 표 미리보기는 여기 없다 — 대화에서 TablePreview 를 부르면 그
// 도구의 화면(ui://)이 호출 줄 아래에 그린다. 이어보기는 결과마다 받은 함수(`Pager`)로 하고, 행을 한 번에 받아 두지 않는다.
//
// 헤더의 "N행 표시 / 전체 M행" 은 지금까지 받은 행과 결과가 알려 준 전체 행 수다.
import { t, currentLang } from '../../i18n';
import { tn } from '../data/breakdown';
import type { GridColumn } from '../data/result-page';
import { ResultRelease, type ReleaseRef } from './release-request';
import { notify } from './store';

const NUMBER_FORMAT = new Intl.NumberFormat(typeof document === 'undefined' ? 'en' : currentLang());
export const PAGE_ROWS = 300;
/** 바닥에서 이만큼 남았을 때 다음 페이지를 당긴다. */
export const LOAD_MORE_THRESHOLD_PX = 400;

/** 답의 항목이 든 내려받기 링크 — quvi-data 가 쓴 그대로(형식 → 주소). */
export type Downloads = Record<string, string>;

/**
 * 본문에 뜬 결과가 답의 항목이면 그 자리 — 그 Workflow 의 도구 호출(`node`)과 그 호출에서 이 사람에게 선 표 목록의 자리(`table`).
 * 파일은 이 자리로 화면 도구 ExportAnswerItem 이 받고, 그 도구가 없는 quvi 면 항목의 링크(`downloads`)로 연다.
 */
export interface ResultRef {
  workflowId: string;
  node: string;
  table: number;
  downloads: Downloads | null;
}

export type Body =
  | { kind: 'message'; text: string }
  | { kind: 'loading' }
  | { kind: 'error'; title: string; message: string }
  | { kind: 'unread'; reason: string; rows: number | null; more: boolean }
  | { kind: 'grid' };

export interface ResultLike {
  columns?: GridColumn[];
  rows?: unknown[][];
  hasMore?: boolean;
  totalRows?: number | null;
  truncated?: boolean;
  accessNotices?: string[];
  accessApplied?: boolean;
}

/** 다음 쪽 — `{rows, hasMore}`. */
export type Pager = () => Promise<{ rows: unknown[][]; hasMore: boolean }>;

export const DbTableView = {
  columns: [] as GridColumn[],
  rows: [] as unknown[][],
  body: { kind: 'message', text: '' } as Body,
  title: 'DB',
  titleTooltip: '',
  rowInfo: '',
  rowInfoPending: false,
  footer: '',
  footerLoading: false,
  notices: '',
  accessBadge: false,

  /** 본문에 뜬 SQL 결과를 만든 SQL — 없으면 null. `table` 과 정확히 반대로 켜진다. */
  querySql: null as string | null,
  /** 본문에 뜬 결과가 답의 SQL 항목의 결과면 그 항목의 자리. */
  resultRef: null as ResultRef | null,
  /** 저장된 결과·편집기 결과의 다음 page 를 받는 함수. 미리보기의 이어보기와 다른 길이다. */
  pager: null as Pager | null,
  /** 컬럼명 → 사용자가 맞춘 폭(px). 필터·정렬로 표를 다시 그려도 유지하고, 다른 테이블을 열면 비운다. */
  columnWidths: new Map<string, number>(),
  totalRows: null as number | null,
  loadedRows: 0,
  hasMore: false,
  loading: false,
  /** load() 마다 증가. 진행 중이던 이어보기 응답이 새 화면에 섞여 붙는 것을 막는다. */
  token: 0,

  async loadMore(): Promise<void> {
    if (this.loading || !this.hasMore || this.body.kind !== 'grid' || !this.pager) return;
    await this.loadMoreResult();
  },

  /** 저장된 결과의 다음 page. 받는 사이 다른 결과로 갈아탔으면 붙이지 않는다(행은 그 탭에 이미 쌓였다). */
  async loadMoreResult(): Promise<void> {
    const token = this.token;
    this.loading = true;
    this.setFooterLoading();
    let page: { rows: unknown[][]; hasMore: boolean };
    try {
      page = await this.pager!();
    } catch (error) {
      if (token === this.token) {
        this.hasMore = false;
        this.setFooter(error instanceof Error && error.message ? error.message : t('chat_db.dbTableView.loadMoreFailed'));
      }
      return;
    } finally {
      this.loading = false;
    }
    if (token !== this.token) return;
    this.appendRows(page.rows);
    this.hasMore = page.rows.length > 0 && page.hasMore;
    this.renderStats({});
  },

  /**
   * SQL 결과를 본문에 띄운다.
   *
   * @param sql 이 결과를 만든 SQL. 없으면 내려받기만 막힌다.
   * @param more 다음 page 를 받는 함수 — 끝까지 내리면 부른다. 뒤에 행이 더 있는지는 `result.hasMore` 가 말한다.
   * @param ref 답의 항목이면 그 자리.
   * @param release 답의 항목이면 그 결과의 좌표 — 결과 옆 해제 요청 줄이 읽는다.
   */
  showQueryResult(result: ResultLike, sql: string | null = null,
    { more = null, ref = null, release = null }: { more?: Pager | null; ref?: ResultRef | null; release?: ReleaseRef | null } = {}):
    void {
    this.resetForQuery(sql);
    this.resultRef = ref;

    this.setTitle(t('chat_db.dbTableView.sqlResult'));
    this.columns = result.columns || [];
    if (this.columns.length === 0) {
      this.showMessage(t('chat_db.dbTableView.noColumns'));
      this.rowInfo = '';
      return;
    }

    this.renderGrid({ rows: result.rows || [] });
    this.pager = more;
    this.hasMore = !!more && !!result.hasMore;
    // 소스가 앞 행만 준 항목의 rowCount 는 받은 행 수다 — 거기 이르렀는데 더 있거나 이미 넘었으면 전체를 모른다.
    const total = result.totalRows ?? null;
    this.totalRows = total != null && (this.loadedRows > total || (this.hasMore && this.loadedRows === total))
      ? null : total;
    this.renderStats(result);
    if (result.truncated) this.setFooter(t('chat_db.dbTableView.capped'));
    // 해제 요청은 저장된 답의 결과에만 선다 — 좌표가 없는 결과(편집기에서 돌린 SQL)에는 Permit 을 줄 범위가 없다.
    if (release) void ResultRelease.show(release);
  },

  /** 문장은 정해졌는데 결과가 아직 없는 자리 — 실행 전 탭이 여기 선다. */
  showQueryPlaceholder(message: string): void {
    this.clearForMessage();
    this.showMessage(message);
  },

  /** 문장은 정해졌고 결과를 받는 중인 자리 — 항목 행을 처음 받는 탭이 여기 선다. */
  showQueryLoading(): void {
    this.clearForMessage();
    this.showLoading();
  },

  /** 실행이 거부됐다 — 사유는 표가 뜨던 그 자리에 뜬다. @param failure 답이 낸 실패의 까닭 종류 — 제목 곁에 선다. */
  showQueryError(message: string, failure = ''): void {
    this.clearForMessage();
    this.showError(message, failure);
  },

  /**
   * 답이 낸 결과를 다시 받지 못했다 — 표가 뜨던 자리에 까닭과 다시 실행이 선다.
   *
   * @param rows 답할 때의 행 수. 모르면 null. @param more 그 행 수가 받은 것까지만인가.
   */
  showQueryUnread(reason: string, rows: number | null, more: boolean): void {
    this.clearForMessage();
    this.body = { kind: 'unread', reason, rows, more };
    this.rowInfoPending = false;
    notify();
  },

  /** 표 대신 문구 하나가 서는 자리로 만든다. 헤더 상태는 결과가 왔을 때와 똑같이 비운다. */
  clearForMessage(): void {
    this.resetForQuery(null);
    this.columns = [];
    this.setTitle('SQL');
    this.rowInfo = '';
    this.accessBadge = false;
  },

  /** 앞 결과의 상태(이어보기·행)를 전부 비운다. */
  resetForQuery(sql: string | null): void {
    this.token++;
    ResultRelease.hide();
    this.querySql = sql || null;
    this.resultRef = null;
    this.pager = null;
    this.totalRows = null;
    this.loadedRows = 0;
    this.hasMore = false;
    this.rows = [];
    this.columnWidths = new Map();
    notify();
  },

  /** 화면 안 제목만 바꾼다. @param tooltip 잘린 제목의 전문. 없으면 제목 글이 그대로 전문이 된다. */
  setTitle(tableName: string | null, tooltip = ''): void {
    this.title = tableName || 'DB';
    this.titleTooltip = tooltip || this.title;
    notify();
  },

  /** 머리의 행 수·컬럼 수 칩과 표 아래 상태줄. */
  renderStats(page: ResultLike): void {
    const loaded = NUMBER_FORMAT.format(this.loadedRows);
    const rows = this.totalRows != null
      ? tn('chat_db.dbTableView.rowsOfTotal', loaded, NUMBER_FORMAT.format(this.totalRows))
      : tn(this.hasMore ? 'chat_db.dbTableView.rowsShownPartial' : 'chat_db.dbTableView.rowsShown', loaded);
    this.rowInfo = `${rows} · ${tn('chat_db.dbTableView.columnCount', this.columns.length)}`;
    this.rowInfoPending = false;
    this.accessBadge = !!page.accessApplied;

    if (this.loadedRows === 0) this.setFooter(t('chat_db.dbTableView.noRows'));
    else this.setFooter(this.hasMore ? '' : t('chat_db.dbTableView.lastRow'));
  },

  /** 지금 본문에 뜬 결과의 권한 고지 — 서버가 완성해 보낸 문장 그대로. 비어 있는 것이 정상값이다. */
  setNotices(notices: string[] | null | undefined): void {
    this.notices = (Array.isArray(notices) ? notices : []).filter(Boolean).join(' ');
    notify();
  },

  renderGrid(page: { rows: unknown[][] }): void {
    this.body = { kind: 'grid' };
    this.rows = [];
    this.loadedRows = 0;
    this.footer = '';
    this.footerLoading = false;
    this.appendRows(page.rows || []);
  },

  appendRows(rows: unknown[][]): void {
    if (this.body.kind !== 'grid') return;
    this.rows = [...this.rows, ...rows];
    this.loadedRows += rows.length;
    notify();
  },

  showMessage(message: string): void {
    this.body = { kind: 'message', text: message };
    this.rowInfo = '';
    this.rowInfoPending = false;
    notify();
  },

  showLoading(): void {
    this.body = { kind: 'loading' };
    // 행 수 칩 자리에 읽는 중을 세운다 — 지난 표의 행 수가 새 표를 기다리는 동안 남지 않는다.
    this.rowInfo = '';
    this.rowInfoPending = true;
    notify();
  },

  /** 사유는 엔진이 준 원문이라 길고 줄이 있다 — CSS 가 줄바꿈을 살린다(.db-view-error-message). */
  showError(message: string, failure = ''): void {
    const title = t('chat_db.dbTableView.runFailed');
    this.body = { kind: 'error', title: failure ? `${title} · ${failure}` : title, message };
    this.rowInfo = '';
    this.rowInfoPending = false;
    notify();
  },

  setFooter(message: string): void {
    this.footer = message;
    this.footerLoading = false;
    notify();
  },

  setFooterLoading(): void {
    this.footerLoading = true;
    notify();
  },
};

export type DbTableViewSort = { column: string; direction: 'asc' | 'desc' };
