// web_quvi shared/event-bus.js 를 옮긴 것 — 작업 공간의 모듈들(탭 줄·편집기·본문·대화 속 상자)이 서로 import 하지 않고 알린다.

type Handler = (payload: any) => void; // eslint-disable-line @typescript-eslint/no-explicit-any -- 사건마다 실리는 것이 다르다

class EventBus {
  private listeners = new Map<string, Handler[]>();

  on(event: string, handler: Handler): () => void {
    if (!this.listeners.has(event)) this.listeners.set(event, []);
    this.listeners.get(event)!.push(handler);
    return () => this.off(event, handler);
  }

  off(event: string, handler: Handler): void {
    const handlers = this.listeners.get(event);
    if (!handlers) return;
    const index = handlers.indexOf(handler);
    if (index !== -1) handlers.splice(index, 1);
  }

  // 구독자의 throw 는 여기서 잡는다 — 새면 뒤 구독자도, emit 을 부른 쪽의 남은 일도 끊긴다.
  // 복사본을 돈다 — 구독자가 emit 중에 off() 하면 다음 구독자를 건너뛴다.
  emit(event: string, payload?: unknown): void {
    const handlers = this.listeners.get(event);
    if (!handlers) return;
    [...handlers].forEach((handler) => {
      try {
        handler(payload);
      } catch (error) {
        console.error(`[eventBus] ${event} handler failed:`, error);
      }
    });
  }

  /** 시험이 모듈 사이의 배선을 처음부터 다시 건다. */
  reset(): void {
    this.listeners.clear();
  }
}

export const eventBus = new EventBus();
