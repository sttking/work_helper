import type { StreamEvent } from './types';

/**
 * SSE 본문을 이벤트로 자른다. 줄이 청크 경계에서 잘려도 `rest` 로 이어 받는다.
 * 읽는 쪽은 `data:` 의 JSON 이 곧 이벤트다(`id:` 는 그 안의 `seq` 와 같다).
 */
export function parseSse(buffer: string): { events: StreamEvent[]; rest: string } {
  const events: StreamEvent[] = [];
  const blocks = buffer.split(/\r\n\r\n|\n\n|\r\r/);
  const rest = blocks.pop() ?? '';
  for (const block of blocks) {
    const data = block
      .split(/\r\n|\n|\r/)
      .filter((line) => line.startsWith('data:'))
      .map((line) => line.slice(5).replace(/^ /, ''))
      .join('\n');
    if (data === '') continue;
    try {
      const event = eventOf(JSON.parse(data));
      if (event) events.push(event);
    } catch {
      // 깨진 조각 하나가 스트림을 끊지 않는다.
    }
  }
  return { events, rest };
}

/** 스트림이 낸 JSON 이 이벤트면 그것, 아니면 null — SSE 의 `data:` 와 소켓의 `data` 가 같은 검사를 지난다. */
export function eventOf(value: unknown): StreamEvent | null {
  return typeof value === 'object' && value !== null
    && typeof (value as StreamEvent).seq === 'number' && typeof (value as StreamEvent).type === 'string'
    ? (value as StreamEvent) : null;
}
