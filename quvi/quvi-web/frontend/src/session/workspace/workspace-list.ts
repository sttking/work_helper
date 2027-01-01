// web_quvi chat-js/chat/workspace-list.js 를 옮긴 것 — 작업 공간을 채울 것을 고르는 창. 빈 편집기는 그 창의 첫 항목이고, 그 아래에 저장한
// SQL 목록이 선다. 표를 여는 길은 없다 — 대화에서 에이전트에게 말하면 그 도구의 화면이 대화에 선다.
import { eventBus } from './event-bus';
import { SidebarSavedSql, type SavedSqlItem } from './sidebar-saved-sql';
import { DbSqlPane } from './db-sql-pane';
import { SqlTabs } from './db-sql-tabs';
import { notify } from './store';

export const WorkspaceList = {
  open: false,
  unsubscribe: null as (() => void) | null,

  init(): void {
    this.unsubscribe?.();
    // 저장한 것이 화면에 나타나야 어디로 갔는지 안다 — 저장이 끝나면 목록을 새로 받는다.
    this.unsubscribe = eventBus.on('workspace:list-kind', () => SidebarSavedSql.ensureLoaded());
  },

  isOpen(): boolean {
    return this.open;
  },

  /** 창에 고를 것이 있는가 — 빈 편집기도 Saved SQL 도 서지 않는 사람에게는 입력칸 메뉴의 문을 세우지 않는다. */
  offered(): boolean {
    return !DbSqlPane.hidden || SidebarSavedSql.available;
  },

  /** 데이터를 담는 문([+]·입력칸 메뉴) — 이 대화의 「직접 연 데이터」 를 패널에 세우고 창을 띄운다. 담을 자리가 어디인지 보인다. */
  openData(): void {
    eventBus.emit('workspace:show-manual');
    this.show();
  },

  show(): void {
    this.open = true;
    SidebarSavedSql.ensureLoaded();
    notify();
  },

  close(): void {
    this.open = false;
    notify();
  },

  openBlank(): void {
    this.close();
    SqlTabs.openBlank();
  },

  /** 하나 고르면 창은 할 일을 다 했다. */
  pickSaved(item: SavedSqlItem): void {
    this.close();
    SidebarSavedSql.open(item);
  },
};
