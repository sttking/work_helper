import { useEffect, useRef } from 'react';
import { listCalls, settleCall } from '../session/api';
import type { Call } from '../session/types';

/**
 * 이 창이 사람에게 할 수 있는 것 — `watching`: 그 대화를 보고 있다, `here`: 다른 화면을 보고 있다(토스트), `notify`: 딴 데 가 있고 이
 * 컴퓨터의 알림을 울릴 수 있다, `none`: 딴 데 가 있고 울릴 길이 없다.
 */
export type Reach = 'watching' | 'here' | 'notify' | 'none';

export interface Screen {
  reach: (sessionId: string) => Reach;
  /** 울리는 것이 이 창으로 정해졌다. */
  ring: (call: Call, reach: Reach) => void;
  /** 누가 울리든, 딴 데 가 있는 이 창의 탭 제목에 표시한다. */
  mark: () => void;
}

/** 그 대화를 보고 있는 창이 먼저 답할 틈 — 그동안 다른 창은 울리지 않는다. */
export const YIELD_MS = 700;

/**
 * 에이전트가 사람을 부른 것 하나를 이 창에서 다룬다. 여러 창·기기 가운데 하나만 울리는 것은 서버가 정한다 — 울려도 된다는 답을 받은 뒤에만
 * 울린다.
 */
export async function answerCall(call: Call, screen: () => Screen, wait: (ms: number) => Promise<void>): Promise<void> {
  if (screen().reach(call.sessionId) !== 'watching') await wait(YIELD_MS);
  // 기다리는 사이에 사람이 돌아왔거나 떠났을 수 있다.
  const reach = screen().reach(call.sessionId);
  if (reach !== 'watching') screen().mark();
  const ring = await settleCall(call.id, reach === 'watching' ? 'watching' : reach === 'none' ? 'off' : 'rang');
  if (ring && (reach === 'here' || reach === 'notify')) screen().ring(call, reach);
}

const pause = (ms: number) => new Promise<void>((done) => { setTimeout(done, ms); });

/** 목록과 같은 신호(`version`)에 부름을 읽는다. 같은 부름을 이 창이 두 번 다루지 않고, 서버에 닿지 못한 것만 다음 읽기에 다시 한다. */
export function useCalls(version: unknown, screen: Screen): void {
  const now = useRef(screen);
  now.current = screen;
  const taken = useRef(new Set<string>());
  const gone = useRef(false);

  useEffect(() => {
    gone.current = false;
    return () => { gone.current = true; };
  }, []);
  useEffect(() => {
    listCalls().then(
      (calls) => {
        if (gone.current) return;
        for (const call of calls) {
          if (taken.current.has(call.id)) continue;
          taken.current.add(call.id);
          answerCall(call, () => now.current, pause).catch(() => { taken.current.delete(call.id); });
        }
      },
      // 이 길이 없는 옛 서버이거나 잠시 끊겼다 — 다음 신호에 다시 읽는다.
      () => undefined,
    );
  }, [version]);
}
