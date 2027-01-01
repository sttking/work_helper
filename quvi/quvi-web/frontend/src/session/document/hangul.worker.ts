import init, { HwpDocument } from '@rhwp/core';
import type { FromHangulWorker, HangulWord, ToHangulWorker } from './hangulDocument';

// 남이 만든 한글 문서를 해석하는 자리. 이 파일의 응답에만 실리는 정책(quring-web 의 ConfinedWorkers)이 출처를 없애고 네트워크를
// 막는다 — 화면이 준 바이트를 읽어 그림과 글을 돌려주는 것이 할 수 있는 전부다.

const host = self as unknown as { onmessage: ((e: MessageEvent<ToHangulWorker>) => void) | null; postMessage: (m: FromHangulWorker) => void };

const pen = new OffscreenCanvas(1, 1).getContext('2d')!;
// 라이브러리가 글자 폭을 이 이름으로 묻는다.
(globalThis as unknown as { measureTextWidth: (font: string, text: string) => number }).measureTextWidth = (font, text) => {
  if (pen.font !== font) pen.font = font;
  return pen.measureText(text).width;
};

let doc: HwpDocument | null = null;

/** 라이브러리가 스스로 멈췄다(panic) — 그 뒤로는 어떤 답도 믿을 수 없다. */
const crashed = (e: unknown) => e instanceof WebAssembly.RuntimeError;

async function open(wasm: ArrayBuffer, file: ArrayBuffer) {
  await init({ module_or_path: wasm });
  host.postMessage({ type: 'ready' });
  try {
    doc = new HwpDocument(new Uint8Array(file));
    const pages = Array.from({ length: doc.pageCount() }, (_, i) => {
      const { width, height } = JSON.parse(doc!.getPageInfo(i)) as { width: number; height: number };
      return { width, height };
    });
    host.postMessage({ type: 'opened', pages });
  } catch (e) {
    // 고정한 버전의 문구(비밀번호·암호)다 — 코드로는 가르지 않는다.
    host.postMessage({ type: 'refused', locked: /\ube44\ubc00\ubc88\ud638|\uc554\ud638/.test(String((e as Error)?.message ?? e)) });
  }
}

function wordsOf(n: number): HangulWord[] {
  const { runs } = JSON.parse(doc!.getPageTextLayout(n)) as { runs: (HangulWord & { displayText?: string })[] };
  return runs.map(({ text, displayText, x, y, w, h }) => ({ text: displayText ?? text, x, y, w, h }));
}

function draw(n: number) {
  try {
    const svg = doc!.renderPageSvg(n - 1);
    let words: HangulWord[] = [];
    try {
      words = wordsOf(n - 1);
    } catch (e) {
      // 글을 고르지 못해도 그림은 보인다.
      if (crashed(e)) return host.postMessage({ type: 'drawn', n, svg, words, crashed: true });
    }
    host.postMessage({ type: 'drawn', n, svg, words });
  } catch (e) {
    host.postMessage({ type: 'failed', n, crashed: crashed(e) });
  }
}

host.onmessage = ({ data }) => {
  if (data.type === 'open') open(data.wasm, data.file).catch(() => host.postMessage({ type: 'unavailable' }));
  else draw(data.n);
};
