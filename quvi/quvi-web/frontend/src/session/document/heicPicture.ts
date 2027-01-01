import HeicWorker from './heic.worker?worker';
import { broken, tooHeavy, unavailable } from './document';

export type ToHeicWorker = { file: ArrayBuffer; longSide: number };
export type FromHeicWorker =
  | { type: 'drawn'; picture: Blob; reduced: boolean }
  | { type: 'refused'; why: 'broken' | 'tooHeavy' };

export const isHeic = (name: string): boolean => /\.(heic|heif)$/i.test(name);

const DRAW_MS = 30_000;
// 휴대폰 사진(12백만 화소)은 줄지 않는 길이.
const LONG_SIDE = 4096;

/**
 * 아이폰의 사진(HEIC)을 브라우저가 그리는 그림으로 바꾼다. 해석은 끊을 수 있는 worker 에서 한다.
 *
 * @throws 그릴 수 없다 — 까닭은 `whyNot`
 */
export async function drawHeic(file: ArrayBuffer): Promise<{ blob: Blob; reduced: boolean }> {
  if (typeof OffscreenCanvas === 'undefined') throw unavailable();
  const worker = new HeicWorker();
  let timer: ReturnType<typeof setTimeout> | undefined;
  try {
    const said = await new Promise<FromHeicWorker>((resolve, reject) => {
      timer = setTimeout(() => reject(tooHeavy()), DRAW_MS);
      worker.onerror = () => reject(unavailable());
      worker.onmessage = ({ data }: MessageEvent<FromHeicWorker>) => resolve(data);
      worker.postMessage({ file, longSide: LONG_SIDE } satisfies ToHeicWorker, [file]);
    });
    if (said.type === 'refused') throw said.why === 'tooHeavy' ? tooHeavy() : broken();
    return { blob: said.picture, reduced: said.reduced };
  } finally {
    clearTimeout(timer);
    worker.terminate();
  }
}
