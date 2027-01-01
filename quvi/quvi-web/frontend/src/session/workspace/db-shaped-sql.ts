// web_quvi chat-js/chat/db-shaped-sql.js 를 옮긴 것 — 「SQL & 데이터」 칸의 권한 적용본 보기. 편집기가 DB 로 보낼 문장을 요청자의 Access
// Rule 까지 걸어 읽기 전용으로 보인다. DB 도구에 가져가면 편집기와 같은 행이 나오는 문장이다.
//
// 편집기 문장은 늘 셰이핑 전 문장이고 실행 때마다 서버가 새로 셰이핑한다. 이 칸은 보이기만 하고 실행으로 되돌아가지 않는다 —
// 셰이핑본은 다시 셰이핑되지 않으므로 여기서 문장을 고쳐 돌리는 길을 두지 않는다. 문장은 버튼을 누를 때 받아 여기에만 두고 어디에도
// 저장하지 않는다.
import { t } from '../../i18n';
import { DataError, shapedSql, type ShapedSqlOutcome } from './data-api';
import { DbSqlPane } from './db-sql-pane';
import { eventBus } from './event-bus';
import { ChatState } from './state';
import { notify } from './store';

export const ShapedSql = {
  /** 뜬 문장. 없으면 칸이 서지 않는다. */
  view: null as ShapedSqlOutcome | null,
  /**
   * 이 배포의 quvi-data 에 이 도구가 없다 — 한 번 `data.notFound` 를 받으면 페이지가 사는 동안 버튼이 서지 않는다. 배포가 도구를
   * 켜는 일은 페이지를 다시 열어야 보인다.
   */
  unavailable: false,
  running: false,
  /** 열기를 부를 때마다 올린다 — 기다리는 사이 칸이 걷히거나 다른 탭으로 옮겨 갔으면 늦게 온 문장을 버린다. */
  token: 0,
  offs: [] as Array<() => void>,

  /** 버튼이 서는가 — 편집기가 서는 자리(SQL 하한선 위)이고 이 배포가 도구를 내줄 때다. */
  offered(): boolean {
    return !DbSqlPane.hidden && !this.unavailable;
  },

  init(): void {
    this.offs.forEach((off) => off());
    // 칸의 문장은 누른 때의 편집기 문장 것이다 — 다른 탭으로 옮겨 가거나 대화가 바뀌면 그 문장이 아니므로 걷는다.
    this.offs = [
      eventBus.on('db:body-owner', () => this.clear()),
      eventBus.on('chat:messages-cleared', () => this.clear()),
      eventBus.on('ui:surface-policy', () => { if (!ChatState.policy.sqlEditor) this.clear(); }),
    ];
  },

  async open(): Promise<void> {
    if (this.running || !this.offered()) return;
    const sql = DbSqlPane.readSql();
    if (!sql) {
      DbSqlPane.setStatus(t('chat_db.dbSqlPane.enterSql'), true);
      return;
    }
    const sessionId = ChatState.currentSessionId;
    if (!sessionId) return;
    const token = ++this.token;
    this.running = true;
    notify();
    try {
      const outcome = await shapedSql(sessionId, sql, DbSqlPane.workflowOf());
      if (token !== this.token) return;
      // 이 배포의 quvi-data 가 결과의 화면을 밝히지 않았다 — 그릴 곳이 없다.
      if (!outcome.resourceUri) {
        this.unavailable = true;
        this.fail(t('chat_db.shapedSql.unavailable'));
        return;
      }
      this.view = outcome;
      notify();
    } catch (error) {
      if (token !== this.token) return;
      if (error instanceof DataError && error.code === 'data.notFound') {
        this.unavailable = true;
        this.fail(t('chat_db.shapedSql.unavailable'));
      } else {
        // 실행과 같은 거부(SELECT 만·권한)가 그대로 온다 — 보일 문장이 없는 이유다.
        this.fail((error instanceof DataError && error.message) || t('chat_db.shapedSql.failed'));
      }
    } finally {
      if (token === this.token) {
        this.running = false;
        notify();
      }
    }
  },

  fail(message: string): void {
    this.clear();
    DbSqlPane.setStatus(message, true);
  },

  clear(): void {
    this.token++;
    const changed = this.view !== null || this.running;
    this.view = null;
    this.running = false;
    if (changed) notify();
  },

  /** 시험이 처음 상태로 되돌린다. */
  reset(): void {
    this.offs.forEach((off) => off());
    this.offs = [];
    this.view = null;
    this.unavailable = false;
    this.running = false;
    this.token = 0;
  },
};
