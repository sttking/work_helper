// 이 사람에게 어느 자리가 서는가 — agent 가 그 사람의 Universe 하한선으로 풀어 준 참/거짓을 그대로 받는다. 화면은 하한선을 따로 풀지 않는다
// (판정이 두 벌이면 갈린 쪽이 화면일 때 안 보여야 할 SQL 이 보인다). 화면의 판정은 보이는 것만 정하고, SQL 을 돌리는 길은 agent 가 같은
// 하한선으로 막는다.
import { authFetch } from '../../auth/token';
import { applySurfacePolicy } from './state';

let latest = 0;

/**
 * 그 대화의 자리를 읽는다 — 자리는 대화가 선 Universe 의 하한선으로 풀리므로 대화가 바뀔 때마다 다시 읽는다. 읽는 동안과 못 읽으면
 * 닫힌 채다 — 모르는 사람을 모두로 읽으면 SQL 자리가 조용히 열린다. 늦게 온 앞 대화의 답은 버린다.
 */
export function loadSurfacePolicy(sessionId: string): Promise<void> {
  const mine = ++latest;
  applySurfacePolicy({});
  return read(sessionId).then((open) => {
    if (mine === latest) applySurfacePolicy(open);
  }, () => {
    if (mine === latest) applySurfacePolicy({});
  });
}

async function read(sessionId: string): Promise<Record<string, boolean>> {
  const res = await authFetch(`/api/chat-surfaces?sessionId=${encodeURIComponent(sessionId)}`);
  if (!res.ok) throw new Error(`http.${res.status}`);
  return ((await res.json()) as { surfaces?: Record<string, boolean> }).surfaces ?? {};
}
