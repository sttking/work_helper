// web_quvi chat-js/chat/saved-sql-folders.js 를 옮긴 것 — 목록 창 「Saved SQL」 탭의 폴더. 행은 SidebarSavedSql 이 그리고, 여기는 그
// 행을 폴더 머리 아래로 묶고 옮기는 일만 한다.
//
// 폴더는 Saved SQL 이 아니라 보는 사람에게 붙는다 — 남이 올린 공용 항목을 내 폴더에 넣어도 공유·소유·SQL 은 그대로고 남의 목록도
// 그대로다. 판정(이름 겹침·길이·개수)은 서버가 하고, 거절 문구를 그대로 띄운다. 폴더를 하나도 안 만든 사람의 목록은 예전 그대로
// 평평하다(머리도, 행의 폴더 버튼도, 끌기도 없다).
//
// 폴더 쓰기는 quvi-data 의 화면 도구다 — 쓰기 전에 quvi-data 가 사람에게 묻고(screen-ask), 사람이 승인했을 때만 쓰인다. 끌어 놓기·
// 메뉴의 고름은 그 물음을 부를 뿐이다. 문구에 "SQL" 을 쓰지 않는다 — 코드를 감춘 화면에서는 같은 목록이 "저장된 데이터" 로 불린다.
import { t } from '../../i18n';
import { showAlert } from '../../components/Toast';
import { NO_FOLDER, groupItems, place, placeOf, readCollapsed, writeCollapsed, type Folder, type FolderGroup,
  type FolderState } from '../../components/listFolderCore';
import { tn } from '../data/breakdown';
import type { CtxMenuItem, CtxMenuSeparator } from '../data/CtxMenu';
import { DataError } from './data-api';
import { NamePrompt } from './name-prompt';
import { screenWrite } from './screen-ask';
import { ChatState } from './state';
import { notify } from './store';
import { ROLE } from './tool-roles';

const COLLAPSE_KEY = 'quvi.savedSql.collapsedFolders';
// 배치의 열쇠는 문자열이다(서버 JSON 의 key) — 숫자 id 로 찾으면 늘 폴더 밖으로 읽힌다.
const idOf = (item: { id: number | string }) => String(item.id);

export interface FolderMenu {
  x: number;
  y: number;
  items: (CtxMenuItem | CtxMenuSeparator)[];
}

export const SavedSqlFolders = {
  state: { folders: [], assign: {} } as FolderState,
  /** 폴더를 읽었나. 못 읽은 동안은 쓰기도 거절되므로 [새 폴더] 를 감춘다. */
  readable: true,
  /** 못 받았다는 알림은 한 번만 — 목록을 다시 받을 때마다 같은 경고가 쌓이면 안 읽힌다. */
  warned: false,
  /** `{id, from}` — 이 목록의 행을 끌 때만 선다. 밖에서 끌려 들어온 것(파일 등)은 받지 않는다. */
  drag: null as { id: string; from: string } | null,
  dropTarget: null as string | null,
  menu: null as FolderMenu | null,

  /** 폴더를 못 읽은 것으로 목록을 막지 않는다 — 폴더 없이 그리고 그렇다고 알린다. */
  adopt(view: FolderState | null | undefined): void {
    if (!view) {
      this.state = { folders: [], assign: {} };
      this.readable = false;
      if (!this.warned) {
        this.warned = true;
        showAlert(t('chat_db.sidebarSavedSql.folder.loadFailed'), 'warning');
      }
      return;
    }
    this.state = { folders: view.folders || [], assign: { ...(view.assign || {}) } };
    this.readable = true;
  },

  folders(): Folder[] {
    return this.state.folders;
  },

  folderOf(id: string): Folder | undefined {
    return this.state.folders.find((f) => f.id === id);
  },

  placeOf(id: string): string {
    return placeOf(this.state, id);
  },

  /** 검색어가 걸리면 걸린 것이 없는 폴더는 세우지 않는다 — 「폴더 없음」 은 늘 선다(폴더에서 빼려면 놓을 자리가 있어야 한다). */
  groupsOf<T extends { id: number | string }>(list: T[], filtered: boolean): FolderGroup<T>[] {
    return groupItems(this.state, list, idOf, filtered, t('chat_report.sidebarReports.noFolder'));
  },

  collapsed(): Set<string> {
    return readCollapsed(COLLAPSE_KEY);
  },

  setCollapsed(folderId: string, value: boolean): void {
    const set = readCollapsed(COLLAPSE_KEY);
    if (value) set.add(folderId);
    else set.delete(folderId);
    writeCollapsed(COLLAPSE_KEY, set);
  },

  toggle(folderId: string, open: boolean): void {
    this.setCollapsed(folderId, open);
    notify();
  },

  openMenu(anchor: HTMLElement, items: FolderMenu['items']): void {
    const rect = anchor.getBoundingClientRect();
    this.menu = { x: rect.left, y: rect.bottom + 4, items };
    notify();
  },

  closeMenu(): void {
    if (!this.menu) return;
    this.menu = null;
    notify();
  },

  /** 행의 폴더 버튼이 여는 메뉴 — 끌기 없이 옮기는 길(키보드). 목록과 같은 순서로 폴더 없음이 끝에 선다. */
  openPicker(anchor: HTMLElement, id: string): void {
    const current = this.placeOf(id);
    this.openMenu(anchor, [
      ...this.folders().map((f) => ({ label: f.name, radio: true, checked: f.id === current,
        action: () => void this.moveTo(id, f.id) })),
      { separator: true },
      { label: t('chat_report.sidebarReports.noFolder'), radio: true, checked: current === NO_FOLDER,
        action: () => void this.moveTo(id, NO_FOLDER) },
    ]);
  },

  /** 폴더 머리의 ⋯ 메뉴. */
  openFolderMenu(anchor: HTMLElement, folder: Folder): void {
    this.openMenu(anchor, [
      { label: t('chat_report.sidebarReports.renameFolder'), icon: 'edit', action: () => void this.rename(folder) },
      { label: t('chat_report.sidebarReports.deleteFolder'), icon: 'trash', action: () => void this.remove(folder) },
    ]);
  },

  /** 바로 옮겨 그리고 묻는다. 거절·실패면 원래 자리로 되돌려 그린다. */
  async moveTo(id: string, folderId: string): Promise<void> {
    const before = this.placeOf(id);
    if (before === folderId) return;
    const apply = (to: string) => {
      this.state = place(this.state, id, to);
      // 접힌 폴더로 옮기면 옮긴 것이 안 보인다 — 펴서 보여 준다.
      if (this.collapsed().has(to)) this.setCollapsed(to, false);
      notify();
    };
    apply(folderId);
    try {
      const view = await this.write(ROLE.folderMove, { itemId: id, folderId: folderId || undefined });
      if (!view) apply(before);
    } catch (error) {
      showAlert(error instanceof DataError ? error.message : t('chat_report.sidebarReports.changeFolderFailed'), 'error');
      apply(before);
    }
  },

  /** 폴더 쓰기는 모두 폴더 전체를 돌려준다 — 목록을 다시 받지 않고 그것으로 다시 묶는다. 사람이 거절했으면 null. */
  async write(tool: string, args: Record<string, string | undefined>): Promise<FolderState | null> {
    const sessionId = ChatState.currentSessionId;
    if (!sessionId) return null;
    const view = await screenWrite<FolderState>(sessionId, tool, args);
    if (!view) return null;
    this.adopt(view);
    notify();
    return view;
  },

  /** 이름 창 안에서 돌린다 — 거절은 사유를 창에 띄운다. 사람이 쓰기를 승인하지 않았으면 false(창이 그렇다고 말하고 친 이름을 든다). */
  async saveIn(tool: string, args: Record<string, string | undefined>, failMessage: string): Promise<boolean> {
    try {
      return (await this.write(tool, args)) !== null;
    } catch (error) {
      throw new Error(error instanceof DataError ? error.message : failMessage);
    }
  },

  async create(): Promise<void> {
    const name = await NamePrompt.show(t('chat_report.sidebarReports.newFolderPrompt'), {
      title: t('chat_report.sidebarReports.newFolder'),
      confirmLabel: t('chat_report.sidebarReports.createConfirm'),
      save: (value) => this.saveIn(ROLE.folderCreate, { name: value }, t('chat_report.sidebarReports.createFolderFailed')),
    });
    if (name) showAlert(t('chat_report.sidebarReports.folderCreated'), 'success');
  },

  async rename(folder: Folder | undefined): Promise<void> {
    if (!folder) return;
    await NamePrompt.show(t('chat_report.sidebarReports.renamePrompt'), {
      title: t('chat_report.sidebarReports.renameFolder'),
      confirmLabel: t('chat_report.sidebarReports.renameConfirm'),
      value: folder.name,
      save: (name) => (name === folder.name ? undefined
        : this.saveIn(ROLE.folderRename, { folderId: folder.id, name }, t('chat_report.sidebarReports.renameFailed'))),
    });
  },

  /**
   * 지우는 것을 확인하는 것은 quvi-data 의 물음이다 — 안에 있던 것이 남는다는 말도 그 물음이 한다(web_quvi 의 확인 창 문구 그대로).
   */
  async remove(folder: Folder | undefined): Promise<void> {
    if (!folder) return;
    try {
      await this.write(ROLE.folderDelete, { folderId: folder.id });
    } catch (error) {
      showAlert(error instanceof DataError ? error.message : t('chat_report.sidebarReports.deleteFolderFailed'), 'error');
    }
  },

  // ── 끌기 ──

  dragStart(id: string): void {
    this.closeMenu();
    this.drag = { id, from: this.placeOf(id) };
  },

  /** 놓아도 아무 일이 없는 자리(제 폴더)는 자리로 치지 않는다 — 강조가 뜨면 옮겨진 줄 안다. */
  dragOver(group: string | null): boolean {
    if (!this.drag) return false;
    const target = group === null || group === this.drag.from ? null : group;
    if (this.dropTarget !== target) {
      this.dropTarget = target;
      notify();
    }
    return target !== null;
  },

  drop(group: string | null): void {
    if (!this.drag) return;
    const { id, from } = this.drag;
    this.endDrag();
    if (group === null || group === from) return;
    void this.moveTo(id, group);
  },

  endDrag(): void {
    this.drag = null;
    this.dropTarget = null;
    notify();
  },

  folderLabel(id: string): string {
    const current = this.folderOf(this.placeOf(id));
    return current ? tn('chat_report.sidebarReports.folderNamed', current.name) : t('chat_report.sidebarReports.addToFolder');
  },

  reset(): void {
    this.state = { folders: [], assign: {} };
    this.readable = true;
    this.warned = false;
    this.drag = null;
    this.dropTarget = null;
    this.menu = null;
  },
};
