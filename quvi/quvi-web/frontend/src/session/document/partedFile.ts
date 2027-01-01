/** 통째로 받지 않고 필요한 자리만 읽는 파일. */
export interface PartedFile {
  length: number;
  /** 파일의 앞부분 — 이미 받은 것이다. */
  head: Uint8Array;
  /**
   * @param end 이 자리 앞까지
   * @throws 읽지 못했거나, 그 사이 파일이 바뀌었다
   */
  read: (begin: number, end: number) => Promise<Uint8Array>;
}

// 이만한 파일은 한 번에 다 받는다.
const HEAD_BYTES = 4 * 1024 * 1024;

export const HEAD_RANGE = `bytes=0-${HEAD_BYTES - 1}`;

const VERSION = 'X-Quring-File-Version';

/**
 * `HEAD_RANGE` 로 물은 답을 읽는다 — 서버가 나눠 주지 않았거나 앞부분이 전부면 파일 전체다.
 *
 * @param again 다른 자리를 묻는 길
 */
export async function partedOr(first: Response, again: (range: string) => Promise<Response>): Promise<Uint8Array | PartedFile> {
  const head = new Uint8Array(await first.arrayBuffer());
  const length = Number(/\/(\d+)$/.exec(first.headers.get('Content-Range') ?? '')?.[1] ?? 0);
  if (first.status !== 206 || length <= head.length) return head;
  const version = first.headers.get(VERSION);
  return {
    length,
    head,
    read: async (begin, end) => {
      const res = await again(`bytes=${begin}-${end - 1}`);
      // 다른 판의 조각을 이어 붙이면 깨진 문서가 된다.
      if (res.status !== 206 || res.headers.get(VERSION) !== version) {
        void res.body?.cancel().catch(() => undefined);
        throw new Error(`part of the file not read: HTTP ${res.status}`);
      }
      return new Uint8Array(await res.arrayBuffer());
    },
  };
}
