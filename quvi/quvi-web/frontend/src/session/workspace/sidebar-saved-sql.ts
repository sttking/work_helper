// web_quvi chat-js/chat/sidebar-saved-sql.js 를 옮긴 것 — 목록 창 「Saved SQL」 탭의 목록.
//
// 저장은 여기가 아니라 결과 위 액션 바에서 한다 — 저장 버튼이 두 곳에 있으면 편집기가 없는 화면에서도 눌려 빈 SQL 저장 실패를 낸다.
// 항목을 누르면 편집기에 채우고 그대로 실행한다: 실행 경로는 편집기의 것 하나뿐이라 여기서 결과를 그리지 않는다. 보관된 SQL 은 셰이핑 전
// 본문이다 — Access Rule 은 실행 시점에 서버가 건다.
//
// 목록에는 내 것과 범위에 열린 공용이 함께 뜬다(공용이 앞). 공용은 남이 올린 것일 수 있어 이름 바꾸기·삭제 버튼이 아예 붙지 않는다.
// 공유·해제는 운영자 화면에만 뜬다. SQL 을 감춘 화면에서는 같은 목록이 "저장된 데이터" 로 불린다.
//
// quring의 문은 quvi-data 의 화면 도구다 — 읽기(ListSavedSql·RunSavedSql)는 바로, 쓰기(저장·이름 바꾸기·공유·
// 해제·삭제)는 quvi-data 가 쓰기 전에 사람에게 묻고 사람이 승인했을 때만 쓰인다(screen-ask). web_quvi 의 삭제·해제 확인 창은 그 물음이
// 대신한다 — 같은 말을 두 번 묻지 않는다.
import { t } from '../../i18n';
import { showAlert } from '../../components/Toast';
import { tn } from '../data/breakdown';
import type { FolderState } from '../../components/listFolderCore';
import { DataError, screenCall } from './data-api';
import { DbSqlPane } from './db-sql-pane';
import { SqlTabs } from './db-sql-tabs';
import { eventBus } from './event-bus';
import { NamePrompt } from './name-prompt';
import { SavedSqlFolders } from './saved-sql-folders';
import { screenWrite } from './screen-ask';
import { ChatState } from './state';
import { notify } from './store';
import { ROLE } from './tool-roles';

/** quvi-data 의 Saved SQL 이름 칸이 받는 길이(글자 수로 보수적으로 잡는다 — 서버는 바이트로 자른다). */
const TITLE_MAX = 80;

export interface SavedSqlItem {
  id: number;
  title: string;
  sql: string;
  shared: boolean;
  mine: boolean;
  /** 남이 올린 공유물이면 올린 사람의 보일 이름. */
  sharedBy: string | null;
}

interface SavedSqlList {
  items?: SavedSqlItem[];
  folders?: FolderState | null;
  mayShare?: boolean;
  accessRulesInUse?: boolean;
}

export type SavedListState =
  | { kind: 'loading' }
  | { kind: 'failed' }
  | { kind: 'ready' };

export const SidebarSavedSql = {
  items: [] as SavedSqlItem[],
  filter: '',
  activeId: null as number | null,
  loaded: false,
  /** 처음 받는 중인 요청 — 받기 전에 탭을 다시 눌러도 한 번만 묻는다. */
  loading: null as Promise<void> | null,
  state: { kind: 'loading' } as SavedListState,
  /** 이 배포의 quvi-data 에 Saved SQL 도구가 있나 — 없으면(화면 도구를 꺼 둔 배포) 탭과 저장 버튼이 서지 않는다. */
  available: true,
  /** 공유를 열 수 있는 사람인가(운영자) — 서버가 목록과 함께 준다. */
  mayShare: false,
  /** 이 범위가 행 권한을 쓰나 — 쓰면 목록 위에 안내가 선다. */
  accessRulesInUse: false,
  unsubscribe: null as (() => void) | null,

  init(): void {
    this.unsubscribe?.();
    // 본문(그리드)의 주인이 바뀌면 선택 표시를 끈다 — 테이블 미리보기·임시 질의가 본문을 가져갔는데 저장 SQL 이 계속 선택돼 보이면
    // 지금 보는 것이 그 SQL 의 결과로 읽힌다.
    this.unsubscribe = eventBus.on('db:body-owner', (owner: { kind?: string; id?: unknown }) => {
      const mine = owner?.kind === 'saved' && owner.id === this.activeId;
      if (mine || this.activeId === null) return;
      this.activeId = null;
      notify();
    });
  },

  /**
   * 받아 둔 목록이 없을 때만 받는다 — 이후 갱신은 저장·수정·삭제가 {@link load} 로 한다. 받았다는 표시는 {@link load} 가 성공했을 때만
   * 선다: 미리 세우면 한 번 못 받은 목록이 실패 안내에 멈춘 채 다시 묻지 않는다.
   */
  ensureLoaded(): void {
    if (this.loaded || this.loading) return;
    this.loading = this.load().finally(() => {
      this.loading = null;
    });
  },

  /** 목록을 다시 받아 그린다. 저장/삭제/이름변경 뒤 화면을 서버 상태에 맞추는 유일한 경로. 폴더도 같은 답에 온다. */
  async load(): Promise<void> {
    const sessionId = ChatState.currentSessionId;
    if (!sessionId) return;
    try {
      const data = (await screenCall<SavedSqlList>(sessionId, ROLE.savedSqlList)).result ?? {};
      this.items = Array.isArray(data.items) ? data.items : [];
      this.mayShare = !!data.mayShare;
      this.accessRulesInUse = !!data.accessRulesInUse;
      SavedSqlFolders.adopt(data.folders);
      this.loaded = true;
      this.state = { kind: 'ready' };
    } catch (error) {
      if (error instanceof DataError && error.code === 'data.notFound') this.available = false;
      else console.warn('Failed to load saved SQL:', error);
      this.state = { kind: 'failed' };
    }
    notify();
  },

  setFilter(value: string): void {
    this.filter = value.trim().toLowerCase();
    notify();
  },

  /** 제목과 SQL 본문을 함께 훑는다 — 이름을 대충 붙여 둔 항목은 안에 쓴 테이블 이름으로 찾는다. */
  visible(): SavedSqlItem[] {
    return this.filter
      ? this.items.filter((item) => `${item.title || ''}\n${item.sql || ''}`.toLowerCase().includes(this.filter))
      : this.items;
  },

  /** 빈 목록·실패의 한 줄 — 감춘 화면에서는 문장이 아니라 데이터라 부른다. */
  emptyText(): string {
    return DbSqlPane.hidden ? t('chat_db.sidebarSavedSql.emptyData') : t('chat_db.sidebarSavedSql.emptySql');
  },

  failedText(): string {
    return DbSqlPane.hidden ? t('chat_db.sidebarSavedSql.loadDataFailed') : t('chat_db.sidebarSavedSql.loadSqlFailed');
  },

  /** 행의 툴팁 — 감춘 화면에는 문장을 흘리지 않는다. 남이 올린 공용은 누구 것인지가 문장보다 먼저다. */
  tooltipOf(item: SavedSqlItem): string {
    const owner = item.sharedBy ? tn('chat_db.sidebarSavedSql.sharedBy', item.sharedBy) : '';
    const body = DbSqlPane.hidden ? item.title : (item.sql || item.title);
    return owner ? `${owner}\n${body}` : body;
  },

  /** 자기 탭으로 열고 실행한다 — 실행은 편집기 경로 하나뿐이라 여기서 결과를 그리지 않는다. 좌표는 quvi-data 가 저장물에서 읽는다. */
  open(item: SavedSqlItem): void {
    this.activeId = item.id;
    notify();
    // 남이 올린 공유물은 편집기가 읽기 전용으로 선다 — 서버가 어차피 남의 수정을 거절한다.
    SqlTabs.openSaved({ id: item.id, name: item.title || '', sql: item.sql || '', readOnly: item.mine === false,
      ownerName: item.sharedBy || '' });
    void DbSqlPane.run();
  },

  /** 편집기에 지금 있는 SQL 을 이름 붙여 저장한다. 호출자는 액션 바의 저장 버튼이다. */
  saveCurrent(): Promise<void> {
    return this.save(DbSqlPane.readSql(), '');
  },

  /**
   * @param suggestedTitle 이름 상자의 초안 — 빈 상자를 주면 사람이 방금 물어본 것을 다시 타이핑하게 된다.
   * @param note 이름 안내 뒤에 이어 붙는 한 문장. 저장 전에 알아야 할 것을 창에서 말한다.
   */
  async save(sql: string, suggestedTitle = '', note = ''): Promise<void> {
    if (!sql) {
      showAlert(DbSqlPane.hidden ? t('chat_db.sidebarSavedSql.nothingDataToSave') : t('chat_db.sidebarSavedSql.nothingSqlToSave'),
        'error');
      return;
    }
    const sessionId = ChatState.currentSessionId;
    if (!sessionId) return;
    // 이름 초안은 그 턴의 질문 그대로다(titleDraft) — 답 탭이 든 Workflow 는 agent 의 것이라 quvi-data 의 turn 을 가리키지 못한다(quvi-data
    // 도 다시 쓰지 못하면 원 발화로 돌아간다). 같은 까닭으로 저장물에 출처 turn 을 싣지 않는다.
    let savedId: number | null = null;
    const prompt = note ? `${t('chat_db.sidebarSavedSql.namePrompt')} ${note}` : t('chat_db.sidebarSavedSql.namePrompt');
    const title = await NamePrompt.show(prompt, {
      title: DbSqlPane.hidden ? t('chat_db.sidebarSavedSql.saveData') : t('chat_db.sidebarSavedSql.saveSql'),
      confirmLabel: t('chat_db.sidebarSavedSql.save'),
      placeholder: t('chat_db.sidebarSavedSql.namePlaceholder'),
      value: suggestedTitle,
      suggest: suggestedTitle ? null : this.titleDraft(),
      save: async (value) => {
        const saved = await this.write<SavedSqlItem>(ROLE.savedSqlSave, { title: value, sql }, t('chat_db.sidebarSavedSql.saveFailed'));
        if (!saved) return false;
        savedId = saved.id ?? null;
        return true;
      },
    });
    if (!title) return;

    showAlert(t('chat_db.sidebarSavedSql.saved'), 'success');
    // 본문에 떠 있는 것이 방금 저장한 그 SQL 의 결과다 — 그 탭을 이 항목의 것으로 넘겨 목록 표식과 본문이 어긋나지 않게 한다.
    this.activeId = savedId;
    if (savedId !== null) SqlTabs.adoptSaved(savedId, title);
    await this.load();
    // 목록이 다른 탭에 있어 저장한 것이 화면에 안 나타나면 어디로 갔는지 알 수 없다.
    eventBus.emit('workspace:list-kind', 'saved');
  },

  /**
   * 이름 초안 — 답의 탭과 Orchestrator 가 직접 돌린 SQL 의 탭은 그 턴의 질문 그대로, 저장이 받는 길이로 자른다. AskData 의 과정 탭과 손으로
   * 연 탭에는 초안이 없다.
   */
  async titleDraft(): Promise<string> {
    const tab = SqlTabs.active();
    const draft = tab?.kind === 'answer' || (tab?.kind === 'step' && tab.kept) ? tab.question || '' : '';
    const oneLine = draft.trim().replace(/\s+/g, ' ');
    return oneLine.length > TITLE_MAX ? oneLine.slice(0, TITLE_MAX) : oneLine;
  },

  async rename(item: SavedSqlItem): Promise<void> {
    const title = await NamePrompt.show(t('chat_db.sidebarSavedSql.renamePrompt'), {
      title: t('chat_db.sidebarSavedSql.rename'),
      confirmLabel: t('chat_db.sidebarSavedSql.change'),
      value: item.title,
      // 이름만 바꿔도 서버는 SQL 을 함께 받는다 — 부분 수정 표면을 따로 두지 않는다. 실행 좌표는 바뀌지 않는다.
      save: async (value) => (value === item.title ? undefined
        : (await this.write(ROLE.savedSqlUpdate, { id: item.id, title: value, sql: item.sql },
          t('chat_db.sidebarSavedSql.renameFailed'))) !== null),
    });
    if (!title || title === item.title) return;
    await this.load();
  },

  /** 공유 축을 뒤집는다 — 내리는 것을 확인하는 것은 quvi-data 의 물음이다(다른 사람 목록에서 사라진다는 말도 그 물음이 한다). */
  async toggleShare(item: SavedSqlItem): Promise<void> {
    try {
      const done = await this.write(item.shared ? ROLE.savedSqlUnshare : ROLE.savedSqlShare, { id: item.id },
        t('chat_db.sidebarSavedSql.shareFailed'));
      if (!done) return;
      showAlert(item.shared ? t('chat_db.sidebarSavedSql.unshared') : t('chat_db.sidebarSavedSql.shared'), 'success');
      await this.load();
    } catch (error) {
      showAlert(error instanceof Error ? error.message : t('chat_db.sidebarSavedSql.shareFailed'), 'error');
    }
  },

  async remove(item: SavedSqlItem): Promise<void> {
    try {
      const done = await this.write(ROLE.savedSqlDelete, { id: item.id }, t('chat_db.sidebarSavedSql.deleteFailed'));
      if (!done) return;
      if (this.activeId === item.id) this.activeId = null;
      SqlTabs.savedDeleted(item.id);
      await this.load();
    } catch (error) {
      showAlert(error instanceof Error ? error.message : t('chat_db.sidebarSavedSql.deleteFailed'), 'error');
    }
  },

  /**
   * 쓰는 화면 도구 하나 — 사람이 물음에 승인했으면 그 결과, 거절했으면 null. 거절된 쓰기는 사유를 message 로 던진다(이름 창이 그것을
   * 띄운 채 친 값을 든다).
   */
  async write<T = unknown>(tool: string, args: Record<string, string | number | boolean | undefined>,
    failMessage: string): Promise<T | null> {
    const sessionId = ChatState.currentSessionId;
    if (!sessionId) return null;
    try {
      return await screenWrite<T>(sessionId, tool, args);
    } catch (error) {
      console.warn(`Failed to call ${tool}:`, error);
      throw new Error(error instanceof DataError && error.message ? error.message : failMessage);
    }
  },

  reset(): void {
    this.items = [];
    this.filter = '';
    this.activeId = null;
    this.loaded = false;
    this.loading = null;
    this.state = { kind: 'loading' };
    this.available = true;
    this.mayShare = false;
    this.accessRulesInUse = false;
  },
};
