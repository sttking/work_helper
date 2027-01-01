// web_quvi 에서 복사해 온 라이브러리(`src/vendor/`)를 쓰는 화면이 처음 부를 때 한 번 싣는다(air-gap, CDN 없음).
// 벤더 파일은 UMD·전역 스크립트라 ES 모듈로 가져오면 전역이 서지 않는다 — 해시 붙은 파일로 내보내 <script> 로 싣는다.
import diffUrl from '@vendor/shared-js/vendor/diff.min.js?url';
import qrcodeUrl from '@vendor/shared-js/vendor/qrcode.js?url';
import exceljsUrl from '@vendor/js/libs/exceljs.min.js?url';
import flatpickrUrl from '@vendor/js/libs/flatpickr/flatpickr.min.js?url';
import flatpickrKoUrl from '@vendor/js/libs/flatpickr/ko.js?url';
import flatpickrCssUrl from '@vendor/css/libs/flatpickr/flatpickr.min.css?url';
import flatpickrThemeUrl from '@vendor/css/libs/flatpickr/flatpickr-theme.css?url';

const loading = new Map<string, Promise<void>>();

export function loadScript(src: string): Promise<void> {
  let p = loading.get(src);
  if (p === undefined) {
    p = new Promise<void>((resolve, reject) => {
      const s = document.createElement('script');
      s.src = src;
      s.onload = () => resolve();
      s.onerror = () => {
        loading.delete(src); // 다음 부름에서 다시 시도한다
        s.remove();
        reject(new Error(`failed to load ${src}`));
      };
      document.head.appendChild(s);
    });
    loading.set(src, p);
  }
  return p;
}

export function loadStyle(href: string): Promise<void> {
  let p = loading.get(href);
  if (p === undefined) {
    p = new Promise<void>((resolve, reject) => {
      const l = document.createElement('link');
      l.rel = 'stylesheet';
      l.href = href;
      l.onload = () => resolve();
      l.onerror = () => {
        loading.delete(href);
        l.remove();
        reject(new Error(`failed to load ${href}`));
      };
      document.head.appendChild(l);
    });
    loading.set(href, p);
  }
  return p;
}

function global<T>(name: string): T {
  const value = (window as unknown as Record<string, T | undefined>)[name];
  if (value === undefined) throw new Error(`${name} did not load`);
  return value;
}

/** jsdiff — `Diff.diffLines` 등. */
export function loadDiff(): Promise<unknown> {
  return loadScript(diffUrl).then(() => global('Diff'));
}

/** qrcode-generator — `qrcode(typeNumber, errorCorrectionLevel)`. */
export function loadQrcode(): Promise<unknown> {
  return loadScript(qrcodeUrl).then(() => global('qrcode'));
}

/** ExcelJS(1MB 남짓) — 엑셀로 내려받는 자리가 처음 부를 때. */
export function loadExcel(): Promise<unknown> {
  return loadScript(exceljsUrl).then(() => global('ExcelJS'));
}

/** flatpickr — 화면 언어가 한국어면 web_quvi 처럼 한국어 판(월요일 시작)으로 둔다. */
export function loadFlatpickr(): Promise<unknown> {
  return Promise.all([loadStyle(flatpickrCssUrl), loadScript(flatpickrUrl)])
    .then(() => Promise.all([loadStyle(flatpickrThemeUrl), loadScript(flatpickrKoUrl)]))
    .then(() => {
      const fp = global<{ localize(l: unknown): void; l10ns?: Record<string, unknown> }>('flatpickr');
      if (document.documentElement.lang === 'ko' && fp.l10ns?.ko) fp.localize(fp.l10ns.ko);
      return fp;
    });
}

// Monaco 는 AMD loader 가 `vs/` 아래 파일을 제 이름으로 받으러 간다 — 해시 붙은 파일 하나로 낼 수 없어 vite.config.ts 가
// 디렉토리째 이 자리에 낸다.
export const MONACO_VS = `${import.meta.env.BASE_URL}vendor/monaco-editor/vs`;

type AmdRequire = ((deps: string[], ok: () => void, fail: (e: unknown) => void) => void)
  & { config(c: object): void; reset?(): void };

let monacoLoad: Promise<unknown> | null = null;

/** Monaco — 실패하면 다음 부름이 다시 받는다(실패한 promise 를 쥐면 새로고침 전까지 편집기가 모두 곧장 실패한다). */
export function loadMonaco(): Promise<unknown> {
  monacoLoad ??= startMonaco().catch((e) => {
    monacoLoad = null;
    throw e;
  });
  return monacoLoad;
}

function startMonaco(): Promise<unknown> {
  const w = window as unknown as { monaco?: unknown; require?: AmdRequire; define?: { amd?: unknown }; MonacoEnvironment?: object };
  if (w.monaco) return Promise.resolve(w.monaco);
  installCanceledGuard();
  const main = () => new Promise<unknown>((resolve, reject) => {
    // CSP 가 blob worker 를 막는다(script-src 'self') — worker 는 같은 출처의 파일로 띄운다.
    w.MonacoEnvironment = { getWorkerUrl: () => `${MONACO_VS}/base/worker/workerMain.js` };
    w.require!.config({ paths: { vs: MONACO_VS } });
    w.require!(['vs/editor/editor.main'], () => {
      // trap: AMD `define` 이 살아 있으면 뒤에 싣는 UMD(marked·diff·exceljs·Chart)가 전역 대신 define 으로 간다 —
      // Monaco 가 나중에 받는 module(sql.js 등)을 위해 define 자체는 남긴다.
      if (w.define) w.define.amd = undefined;
      const monaco = w.monaco as { editor: { remeasureFonts(): void } };
      document.fonts?.load("1em 'JetBrains Mono'").then(() => monaco.editor.remeasureFonts(), () => {});
      resolve(monaco);
    }, reject);
  });
  // 앞선 시도가 loader 는 싣고 editor.main 에서 실패했으면, loader 는 받지 못한 module 을 실패로 기억한다 — 비우고 다시 청한다.
  if (typeof w.require === 'function' && typeof w.require.reset === 'function') {
    w.require.reset();
    return main();
  }
  return loadScript(`${MONACO_VS}/loader.js`).then(main);
}

// 편집기를 닫으면 Monaco 는 걸어 둔 지연 작업을 "Canceled" 로 거절하는데 받을 쪽이 이미 닫혀 페이지 오류로 올라온다 — 그 거절만 삼킨다.
let guarded = false;
function installCanceledGuard() {
  if (guarded) return;
  guarded = true;
  const canceled = (e: unknown) => e instanceof Error && e.name === 'Canceled' && e.message === 'Canceled';
  window.addEventListener('unhandledrejection', (e) => { if (canceled(e.reason)) e.preventDefault(); });
  window.addEventListener('error', (e) => { if (canceled(e.error)) e.preventDefault(); });
}
