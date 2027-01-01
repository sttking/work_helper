/** Canvas 의 탭들(session/canvas/tabs.ts) — 파일 이름이 들어 있다. */
export const CANVAS_TABS_KEY = 'quring.canvasTabs';

/** 로그아웃을 고른 사람의 것을 이 브라우저에서 지운다. 어느 화면에서 나가든 지우도록 그 화면의 코드를 부르지 않는다. */
export function forgetOnSignOut(): void {
  try {
    window.localStorage.removeItem(CANVAS_TABS_KEY);
  } catch {
    // 사이트 데이터가 막힌 브라우저 — 남긴 것도 없다.
  }
}
