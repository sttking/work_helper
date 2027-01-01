import HangulWorker from './hangul.worker?worker';
import { broken, locked, tooHeavy, unavailable } from './document';
import type { PageSize } from './DocumentPages';

/** 고를 수 있는 글 한 토막 — 자리는 쪽의 제 크기(px)로. */
export interface HangulWord {
  text: string;
  x: number;
  y: number;
  w: number;
  h: number;
}

export type ToHangulWorker = { type: 'open'; wasm: ArrayBuffer; file: ArrayBuffer } | { type: 'draw'; n: number };
export type FromHangulWorker =
  | { type: 'ready' }
  | { type: 'opened'; pages: PageSize[] }
  | { type: 'refused'; locked: boolean }
  | { type: 'unavailable' }
  /** `crashed` — 이 답은 쓸 수 있지만 worker 는 더 쓸 수 없다. */
  | { type: 'drawn'; n: number; svg: string; words: HangulWord[]; crashed?: boolean }
  | { type: 'failed'; n: number; crashed: boolean };

export interface HangulDocument {
  pages: PageSize[];
  /** @param n 1부터. 차례를 기다리는 동안 `signal` 이 끊기면 그리지 않는다 */
  draw: (n: number, signal: AbortSignal) => Promise<{ svg: string; words: HangulWord[] }>;
  close: () => void;
}

/** 라이브러리의 파일들이 놓인 자리(vite.config.ts) — 버전이 주소에 든다. */
const WASM_PATH = `/vendor/rhwp-${__RHWP_VERSION__}/rhwp.wasm.gz`;
// 표 하나가 수백 쪽인 문서는 배치를 셈하는 데만 몇 분이 걸린다 — 그런 문서는 여기까지만 기다린다.
const OPEN_MS = 30_000;
const DRAW_MS = 15_000;
// 그리다 죽은 worker 를 다시 띄우는 횟수 — 쪽마다 죽는 문서가 여는 일을 끝없이 되풀이하지 않게.
const MAX_RESTARTS = 3;

async function library(): Promise<ArrayBuffer> {
  const res = await fetch(WASM_PATH);
  if (!res.ok || res.body === null) throw unavailable();
  // 앞단이 압축을 켜지 않은 곳에서도 작게 받도록 눌러 둔 파일이다. 앞단이 이미 풀었으면 그대로 쓴다.
  const bytes = await res.arrayBuffer();
  if (new Uint8Array(bytes, 0, 2).join() !== '31,139') return bytes;
  return new Response(new Blob([bytes]).stream().pipeThrough(new DecompressionStream('gzip'))).arrayBuffer();
}

/** worker 하나에 문서 하나 — 열렸거나, 까닭을 던지고 끝난다. */
async function start(bytes: Uint8Array, signal: AbortSignal): Promise<{ worker: Worker; pages: PageSize[] }> {
  if (typeof OffscreenCanvas === 'undefined' || typeof DecompressionStream === 'undefined') throw unavailable();
  const wasm = await library();
  signal.throwIfAborted();
  const worker = new HangulWorker();
  try {
    const pages = await new Promise<PageSize[]>((resolve, reject) => {
      let timer: ReturnType<typeof setTimeout>;
      signal.addEventListener('abort', () => reject(signal.reason), { once: true });
      worker.onerror = () => { clearTimeout(timer); reject(unavailable()); };
      worker.onmessage = ({ data }: MessageEvent<FromHangulWorker>) => {
        if (data.type === 'ready') timer = setTimeout(() => reject(tooHeavy()), OPEN_MS);
        else {
          clearTimeout(timer);
          if (data.type === 'opened') resolve(data.pages);
          else reject(data.type === 'refused' ? (data.locked ? locked() : broken()) : unavailable());
        }
      };
      const file = bytes.slice().buffer;
      worker.postMessage({ type: 'open', wasm, file } satisfies ToHangulWorker, [wasm, file]);
    });
    if (pages.length === 0) throw broken();
    return { worker, pages };
  } catch (e) {
    worker.terminate();
    throw e;
  }
}

/**
 * 한글 문서(.hwp·.hwpx)를 연다. 해석은 끊을 수 있는 worker 에서 한다 — 멈추지 않는 문서도 화면을 붙들지 못한다.
 *
 * @throws 열 수 없다 — 까닭은 `whyNot`
 */
export async function openHangul(bytes: Uint8Array, signal: AbortSignal): Promise<HangulDocument> {
  const { worker: first, pages } = await start(bytes, signal);
  let worker: Worker | null = first;
  let restarts = 0;
  const drop = () => {
    worker?.terminate();
    worker = null;
  };

  const ask = async (n: number) => {
    if (worker === null) {
      if (restarts++ >= MAX_RESTARTS) throw broken();
      worker = (await start(bytes, signal)).worker;
    }
    const at = worker;
    return new Promise<{ svg: string; words: HangulWord[] }>((resolve, reject) => {
      const timer = setTimeout(() => { drop(); reject(tooHeavy()); }, DRAW_MS);
      at.onerror = () => { clearTimeout(timer); drop(); reject(broken()); };
      at.onmessage = ({ data }: MessageEvent<FromHangulWorker>) => {
        if ((data.type !== 'drawn' && data.type !== 'failed') || data.n !== n) return;
        clearTimeout(timer);
        if (data.crashed) drop();
        if (data.type === 'drawn') resolve(data);
        else reject(broken());
      };
      at.postMessage({ type: 'draw', n } satisfies ToHangulWorker);
    });
  };

  // 한 번에 한 쪽 — 빠르게 넘긴 쪽은 차례가 오기 전에 빠진다.
  let turn: Promise<unknown> = Promise.resolve();
  signal.addEventListener('abort', drop, { once: true });
  return {
    pages,
    draw: (n, leaving) => {
      const mine = turn.then(() => {
        leaving.throwIfAborted();
        signal.throwIfAborted();
        return ask(n);
      });
      turn = mine.catch(() => undefined);
      return mine;
    },
    close: drop,
  };
}
