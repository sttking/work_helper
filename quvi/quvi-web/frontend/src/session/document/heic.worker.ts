import libheif from 'libheif-js/libheif-wasm/libheif-bundle.mjs';
import type { FromHeicWorker, ToHeicWorker } from './heicPicture';

// 남이 만든 HEIC 을 해석하는 자리 — 한글 문서의 worker 와 같은 정책(quring-web 의 ConfinedWorkers)이 출처와 네트워크를 없앤다. 브라우저는
// Safari 말고는 이 형식을 그리지 못한다.

const host = self as unknown as { onmessage: ((e: MessageEvent<ToHeicWorker>) => void) | null; postMessage: (m: FromHeicWorker) => void };

// 펴면 한 화소에 4바이트이고, 줄이기 전에 통째로 편다.
const MAX_PIXELS = 100_000_000;

async function draw(file: ArrayBuffer, longSide: number): Promise<FromHeicWorker> {
  const lib = await libheif();
  const images = new lib.HeifDecoder().decode(new Uint8Array(file));
  const image = images.find((i) => i.is_primary()) ?? images[0];
  if (image === undefined) return { type: 'refused', why: 'broken' };
  const width = image.get_width();
  const height = image.get_height();
  if (width * height > MAX_PIXELS) return { type: 'refused', why: 'tooHeavy' };
  const pixels = new ImageData(width, height);
  const drawn = await new Promise<boolean>((resolve) => image.display(pixels, (out) => resolve(out !== null)));
  if (!drawn) return { type: 'refused', why: 'broken' };
  const scale = Math.min(1, longSide / Math.max(width, height));
  const canvas = new OffscreenCanvas(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)));
  const whole = await createImageBitmap(pixels);
  const pen = canvas.getContext('2d')!;
  pen.imageSmoothingQuality = 'high';
  pen.drawImage(whole, 0, 0, canvas.width, canvas.height);
  // webp 는 비치는 자리를 지킨다. 그것을 만들지 못하는 브라우저는 png 를 준다.
  return { type: 'drawn', picture: await canvas.convertToBlob({ type: 'image/webp', quality: 0.92 }), reduced: scale < 1 };
}

host.onmessage = ({ data }) => {
  draw(data.file, data.longSide).then(host.postMessage.bind(host), () => host.postMessage({ type: 'refused', why: 'broken' }));
};
