/** 대화와 방의 그림 파일 — 무엇을 그림으로 그리고 무엇을 여느 파일로 두는지. */

const BY_NAME = /\.(png|jpe?g|gif|webp)$/i;

// 썸네일도 원본을 받아 줄여 그린다. 이를 넘는 그림은 여느 파일처럼 내려받는다.
export const MAX_PICTURE_BYTES = 20 * 1024 * 1024;
// 작은 파일도 펴면 한 화소에 4바이트다 — 남이 보낸 그림 하나가 보는 사람의 탭을 멈추지 못하게 한다.
export const MAX_PICTURE_PIXELS = 50_000_000;

/** 이름과 크기로 보아 그림으로 그려 볼 파일인가 — SVG 는 script 를 담을 수 있어 여느 파일이다. */
export const mayBePicture = (name: string, size?: number): boolean => BY_NAME.test(name) && (size ?? 0) <= MAX_PICTURE_BYTES;

export interface PictureFacts {
  type: 'image/png' | 'image/jpeg' | 'image/gif' | 'image/webp';
  width: number;
  height: number;
}

/** 바이트가 말하는 형식과 크기 — 이름이 무엇이든 네 형식이 아니면 null. */
export function pictureFacts(bytes: Uint8Array): PictureFacts | null {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const text = (at: number, n: number) => String.fromCharCode(...bytes.subarray(at, at + n));
  const u24 = (at: number) => view.getUint16(at, true) + (view.getUint8(at + 2) << 16);
  try {
    if (text(0, 8) === '\x89PNG\r\n\x1a\n') return { type: 'image/png', width: view.getUint32(16), height: view.getUint32(20) };
    if (/^GIF8[79]a$/.test(text(0, 6))) return { type: 'image/gif', width: view.getUint16(6, true), height: view.getUint16(8, true) };
    if (text(0, 4) === 'RIFF' && text(8, 4) === 'WEBP') {
      const type = 'image/webp';
      switch (text(12, 4)) {
        case 'VP8X':
          return { type, width: u24(24) + 1, height: u24(27) + 1 };
        case 'VP8L': {
          const bits = view.getUint32(21, true);
          return { type, width: (bits & 0x3fff) + 1, height: ((bits >>> 14) & 0x3fff) + 1 };
        }
        case 'VP8 ':
          return { type, width: view.getUint16(26, true) & 0x3fff, height: view.getUint16(28, true) & 0x3fff };
        default:
          return null;
      }
    }
    if (view.getUint16(0) === 0xffd8) return jpegFacts(view);
  } catch (e) {
    // 머리가 잘린 파일 — 읽을 자리를 벗어났다.
    if (!(e instanceof RangeError)) throw e;
  }
  return null;
}

function jpegFacts(view: DataView): PictureFacts | null {
  let at = 2;
  for (;;) {
    if (view.getUint8(at) !== 0xff) return null;
    const marker = view.getUint8(at + 1);
    if (marker === 0xff) { // 채우는 바이트
      at += 1;
      continue;
    }
    // SOF0–15 — 그 사이의 DHT(c4)·JPG(c8)·DAC(cc)는 크기를 말하지 않는다.
    if (marker >= 0xc0 && marker <= 0xcf && ![0xc4, 0xc8, 0xcc].includes(marker)) {
      return { type: 'image/jpeg', height: view.getUint16(at + 5), width: view.getUint16(at + 7) };
    }
    if (marker === 0xd9 || marker === 0xda) return null;
    at += 2 + view.getUint16(at + 2);
  }
}

/**
 * 받은 파일을 그릴 그림으로 — 그릴 수 없으면 null.
 *
 * @param size 그 말이 보낸, 또는 그 답이 만든 파일의 크기. 다르면 같은 이름에 다른 파일이 들어선 것이라 그 자리의 그림이 아니다.
 */
export async function pictureOf(res: Response, size?: number): Promise<Blob | null> {
  if (!res.ok || Number(res.headers.get('Content-Length') ?? 0) > MAX_PICTURE_BYTES) {
    void res.body?.cancel().catch(() => undefined);
    return null;
  }
  const bytes = new Uint8Array(await res.arrayBuffer());
  if (bytes.length > MAX_PICTURE_BYTES || (size !== undefined && size !== bytes.length)) return null;
  const facts = pictureFacts(bytes);
  if (facts === null || facts.width * facts.height > MAX_PICTURE_PIXELS || facts.width * facts.height === 0) return null;
  // 형식은 바이트에서 읽은 것만 단다 — 서버나 이름이 말한 형식으로 열리는 길을 두지 않는다.
  return new Blob([bytes], { type: facts.type });
}
