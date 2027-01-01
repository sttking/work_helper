/** 화이트보드가 글꼴을 찾는 자리(vite.config.ts 의 `excalidrawDirectory`) — 라이브러리보다 먼저 실려야 한다. */
declare global {
  interface Window {
    EXCALIDRAW_ASSET_PATH?: string;
  }
}

window.EXCALIDRAW_ASSET_PATH = `/vendor/excalidraw-${__EXCALIDRAW_VERSION__}/`;

export {};
