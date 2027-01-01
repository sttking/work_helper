/** 동영상과 소리 파일 — 이름은 틀어 볼지만 정하고, 무엇인지는 바이트가 정한다. */

const BY_NAME = /\.(mp4|m4v|mov|webm|ogv|mp3|m4a|wav|ogg|oga)$/i;

export const mayBeMedia = (name: string): boolean => BY_NAME.test(name);

/** 바이트가 말하는 형식 — 브라우저가 틀 수 있는 그릇이 아니면 null. 안의 코덱을 트는지는 브라우저가 안다. */
export function mediaType(head: Uint8Array): string | null {
  const text = (at: number, n: number) => String.fromCharCode(...head.subarray(at, at + n));
  // MP4 와 QuickTime 은 같은 그릇이다 — 브라우저는 video/quicktime 이라 하면 안을 보지 않고 거절한다.
  if (text(4, 4) === 'ftyp') return text(8, 4).startsWith('M4A') ? 'audio/mp4' : 'video/mp4';
  if (text(0, 4) === '\x1a\x45\xdf\xa3') return 'video/webm';
  if (text(0, 4) === 'OggS') return text(28, 8).includes('theora') ? 'video/ogg' : 'audio/ogg';
  if (text(0, 4) === 'RIFF' && text(8, 4) === 'WAVE') return 'audio/wav';
  if (text(0, 3) === 'ID3' || (head[0] === 0xff && (head[1]! & 0xe6) === 0xe2)) return 'audio/mpeg';
  return null;
}

/** 받은 파일을 틀 것으로 — 틀 수 없으면 null. */
export async function mediaOf(res: Response): Promise<Blob | null> {
  const blob = await res.blob();
  const type = mediaType(new Uint8Array(await blob.slice(0, 64).arrayBuffer()));
  // 형식은 바이트에서 읽은 것만 단다 — 이름이나 서버가 말한 형식으로 열리지 않는다.
  return type === null ? null : blob.slice(0, blob.size, type);
}

const MAX_INDEX_BYTES = 16 * 1024 * 1024;

/** MP4·MOV 의 차례(`moov`)가 움직이는 그림의 줄을 말하는가 — 소리만 든 파일과 브라우저가 그림을 풀지 못한 파일을 가른다. */
export async function hasPictures(blob: Blob): Promise<boolean> {
  if (blob.type !== 'video/mp4') return false;
  for (let at = 0; at + 8 <= blob.size;) {
    const head = new DataView(await blob.slice(at, at + 16).arrayBuffer());
    const kind = String.fromCharCode(head.getUint8(4), head.getUint8(5), head.getUint8(6), head.getUint8(7));
    const said = head.getUint32(0);
    const size = said === 1 && head.byteLength >= 16 ? Number(head.getBigUint64(8)) : said === 0 ? blob.size - at : said;
    if (size < 8) return false;
    if (kind === 'moov') {
      const index = new TextDecoder('latin1').decode(await blob.slice(at, at + Math.min(size, MAX_INDEX_BYTES)).arrayBuffer());
      return /hdlr[^]{8}vide/.test(index);
    }
    at += size;
  }
  return false;
}
