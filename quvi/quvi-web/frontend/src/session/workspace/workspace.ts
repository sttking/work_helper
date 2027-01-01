// web_quvi chat-js/chat/workspace.js 를 옮긴 것 — 대화 옆의 결과 패널(「SQL & 데이터」).
//
// 패널은 사람이 열 때만 선다 — 대화 속 데이터 상자를 누르거나 입력칸 메뉴·탭 줄의 [+] 로 담을 때뿐이다. 답이 도착해도 패널은 열리지 않고,
// 열려 있어도 다른 탭으로 옮겨 가지 않는다: 도착한 것은 대화에 상자로 서고 탭 줄에 자리를 얻는다.
// 패널은 지금 대화의 것만 보인다. 대화를 바꾸면 패널이 닫히고, 다시 열면 그 대화의 답이 낸 것만 선다.
// 패널이 닫혀도 폭만 0 이다 — 열린 탭·편집기가 그대로 남아 다시 열면 하던 자리가 이어진다.
//
// 탭 줄에서 서 있는 탭이 무엇을 보일지 정한다 — Canvas 탭이면 'canvas', SQL 탭이면 'sql' 이다. 둘은 같은 Canvas 의 탭이다.
// Canvas 페이지가 없으면 Canvas 탭 자리에는 빈 안내만 선다.
import { eventBus } from './event-bus';
import { NARROW } from './narrow';
import { notify } from './store';

export const SURFACE_CANVAS = 'canvas';
export const SURFACE_SQL = 'sql';
export type Surface = typeof SURFACE_CANVAS | typeof SURFACE_SQL;

export const Workspace = {
  /** Canvas 가 만들어지는 중인가. 탭이 저절로 옮겨 가는 것만 막는다 — quring의 Canvas 는 그 자리에서 만들어지지 않아 늘 거짓이다. */
  canvasBusy: false,
  opened: false,
  full: false,
  /** 폰의 띠에서 입력칸을 폈는가 — 패널을 여닫을 때마다 접힌 채로 돌아간다. */
  dockAsking: false,
  activeSurface: SURFACE_CANVAS as Surface,

  init(): void {
    NARROW.addEventListener('change', () => notify());
    // 대화가 바뀌었다 — 떠난 대화의 것을 보이던 패널은 닫는다. 같은 대화를 다시 읽는 것은 떠난 것이 아니다 — 거기서 닫으면
    // 도착한 답이 보던 화면을 걷는다.
    eventBus.on('chat:messages-cleared', ({ reread = false } = {}) => {
      if (!reread) this.close();
    });
  },

  isSqlActive(): boolean {
    return this.activeSurface === SURFACE_SQL;
  },

  isCanvasActive(): boolean {
    return this.activeSurface === SURFACE_CANVAS;
  },

  isOpen(): boolean {
    return this.opened;
  },

  /**
   * SQL 탭을 세운다. 사람이 그 탭을 고른 것이면 닫혀 있던 패널도 연다.
   *
   * @param auto 사람이 고른 것이 아니라 서 있던 탭이 제자리에서 다른 탭으로 바뀌는 경우(과정 탭 → 항목 탭). SQL 탭이 이미 서 있던
   *        때만 통과하고, Canvas 가 만들어지는 중이면 거절되며, 통과해도 패널을 열지 않는다.
   * @return 실제로 SQL 탭이 섰는지. 거절됐다면 호출자가 도착 사실을 자리 줄에 남겨야 한다.
   */
  selectSql({ auto = false }: { auto?: boolean } = {}): boolean {
    if (auto && (this.canvasBusy || !this.isSqlActive())) return false;
    this.applySurface(SURFACE_SQL);
    if (!auto) this.open();
    return true;
  },

  /** Canvas 탭을 세운다. SQL 탭의 자리는 그대로 둔다 — 탭을 옮기는 것과 버리는 것은 다른 동작이다. */
  selectCanvas(): void {
    this.applySurface(SURFACE_CANVAS);
  },

  open(): void {
    if (!this.opened) this.applyOpen(true);
  },

  close(): void {
    // 폰에서 닫는 것은 전체 화면을 끝내지 않는다 — 전체 화면은 넓은 화면의 것이라 넓어지면 사람이 둔 그대로 선다.
    if (!NARROW.matches) this.applyFull(false);
    this.applyOpen(false);
  },

  /** 열림은 저장하지 않는다 — 페이지를 열 때 패널이 저절로 서면 그것이 곧 사람이 요청하지 않은 열림이다. */
  applyOpen(open: boolean): void {
    this.opened = open === true;
    this.dockAsking = false;
    this.emitShown();
    notify();
  },

  /** 대화 속 상자가 켜짐을 가르는 재료. */
  emitShown(): void {
    eventBus.emit('workspace:shown-changed', { open: this.opened, surface: this.activeSurface });
  },

  /** 전체 화면 — 대화 칸을 폭 0 으로 접고 패널이 화면을 다 쓴다. 대화는 남아 돌아오면 하던 자리가 이어진다. */
  applyFull(full: boolean): void {
    this.full = full === true && this.opened;
    notify();
  },

  /** 전체 화면이면 그것을 끝낸다. 끝냈으면 true — Esc 가 다른 일로 흐르지 않게. 폰에서는 끝내지 않는다. */
  exitFull(): boolean {
    if (!this.full || !this.opened || NARROW.matches) return false;
    this.applyFull(false);
    return true;
  },

  /**
   * 대화 칸이 화면에서 빠져 있는가 — 전체 화면이거나, 폰에서 패널이 열려 있을 때(폰은 한 번에 한 칸). 폰에서는 빠진 대화가 아래 띠로
   * 남는다(isChatDocked) — 띠는 보이고 눌리므로 inert 는 `isChatHidden() && !isChatDocked()` 에만 건다.
   */
  isChatHidden(): boolean {
    return this.opened && (this.full || NARROW.matches);
  },

  /**
   * 대화가 화면 아래의 얇은 띠로 서 있는가 — 폰에서 패널이 보이는 동안. 띠는 한 줄로 접혀 있어 패널이 화면을 거의 다 쓰고, [질문 입력]을
   * 누른 동안만 입력칸과 가장 최근 답이 선다(isDockFolded). [대화 펴기]를 누르면 패널이 닫히고 전체 화면 대화가 선다. 이 모양은 저장하지
   * 않는다 — 폰에서 여닫은 것이 넓은 화면의 배치를 바꾸지 않는다.
   */
  isChatDocked(): boolean {
    return NARROW.matches && this.opened;
  },

  /** 띠가 한 줄로 접혀 있는가 — 대화의 몸(입력칸 포함)은 자리를 차지하지 않는다. */
  isDockFolded(): boolean {
    return this.isChatDocked() && !this.dockAsking;
  },

  /** 띠의 입력칸을 펴거나 접는다. 패널은 그대로다. */
  askInDock(asking: boolean): void {
    this.dockAsking = asking && this.isChatDocked();
    notify();
  },

  /** 빠져 있던 입력칸을 다시 세운다 — 패널은 열린 채다. */
  showComposer(): void {
    if (this.isChatDocked()) this.askInDock(true);
    else if (this.full) this.applyFull(false);
  },

  applySurface(surface: Surface): void {
    this.activeSurface = surface;
    this.emitShown();
    notify();
  },

  /** 시험이 처음 상태로 되돌린다. */
  reset(): void {
    this.opened = false;
    this.full = false;
    this.dockAsking = false;
    this.activeSurface = SURFACE_CANVAS;
    this.canvasBusy = false;
  },
};
