// Purpose: invariant — 화면의 자동 로그아웃 시계는 사람의 입력만 씀으로 센다. 시계가 끝낸 세션은 만료로, 사람이 고른 로그아웃은
// logout 으로 서버에 알리고(둘을 같은 요청으로 보내면 Audit Log 가 쓰지 않아 끝난 것까지 사람이 나간 것으로 남긴다), 끊는 요청은
// 서버에 닿을 때까지 다시 보내며, 화면의 시계가 끝나기 전에는 서버의 세션이 끝나지 않는다. web_quvi session-timeout 시험을 옮겼다.
import { describe, expect, test } from 'vitest';
import { EXPIRE_PATH, EXTEND_PATH, KEEPALIVE_KEY, LAST_KEY, LOGOUT_PATH, EXPIRED_KEY, ENDED_BY_KEY, SessionClock } from './sessionClock';

const TIMEOUT = 600;
const START = 1_000_000;

function response(status: number, body: unknown = {}): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

// answer(path): 서버에 닿은 요청의 답 — 던지면 닿지 못한 것(네트워크 오류)이다.
function load(answer: (path: string) => Response = (p) => (p === EXTEND_PATH ? response(200, { idleSeconds: TIMEOUT }) : new Response(null, { status: 204 }))) {
  const clock = { now: START };
  const calls: string[] = [];
  const timers: Array<() => void> = [];
  const stored = new Map<string, string>();
  // 서버 세션이 마지막으로 연장된 때 — 연장 요청이 닿을 때마다 민다.
  const server = { lastAccess: START };
  const c = new SessionClock({
    now: () => clock.now,
    post: (path) => {
      calls.push(path);
      if (path === EXTEND_PATH) server.lastAccess = clock.now;
      try {
        return Promise.resolve(answer(path));
      } catch (e) {
        return Promise.reject(e);
      }
    },
    storage: { getItem: (k) => stored.get(k) ?? null, setItem: (k, v) => void stored.set(k, v) },
    setTimeout: (fn) => timers.push(fn),
  });
  return { c, clock, calls, timers, stored, server };
}

const settle = () => new Promise((resolve) => setTimeout(resolve, 0));

async function started(answer?: (path: string) => Response) {
  const t = load(answer);
  await t.c.start();
  t.calls.length = 0;
  return t;
}

function runUntilClockEnds(t: Awaited<ReturnType<typeof started>>) {
  for (let i = 0; i < 2 * TIMEOUT && !t.c.expired; i++) {
    t.clock.now += 1000;
    expect(t.clock.now - t.server.lastAccess, `서버의 세션이 화면보다 먼저 끝났다: ${(t.clock.now - START) / 1000}초`)
      .toBeLessThanOrEqual(TIMEOUT * 1000);
    t.c.tick();
  }
  expect(t.calls).toContain(EXPIRE_PATH);
}

describe('끝내는 요청', () => {
  test('쓰지 않은 시간이 다 되면 만료로 알린다', async () => {
    const t = await started();
    t.clock.now += (TIMEOUT + 1) * 1000;
    t.c.tick();
    expect(t.calls).toEqual([EXPIRE_PATH]);
    expect(t.c.view().state).toBe('expired');
  });

  test('안내 창에서 고른 로그아웃은 logout 으로 알린다', async () => {
    const t = await started();
    t.c.signOutHere();
    expect(t.calls).toEqual([LOGOUT_PATH]);
  });

  test('끊는 요청이 서버에 닿지 못하면 닿을 때까지 다시 보낸다', async () => {
    let down = 2;
    const t = await started((p) => {
      if (p === EXPIRE_PATH && down-- > 0) throw new TypeError('Failed to fetch');
      return response(200, { idleSeconds: TIMEOUT });
    });
    t.clock.now += (TIMEOUT + 1) * 1000;
    t.c.tick();
    await settle();
    t.timers.shift()!();
    await settle();
    t.timers.shift()!();
    await settle();
    expect(t.calls.filter((p) => p === EXPIRE_PATH)).toHaveLength(3);
    expect(t.timers).toHaveLength(0);
  });

  test('앞단이 닿지 못한 답(502·503·504)도 다시 보낸다', async () => {
    let gateway = 1;
    const t = await started((p) => (p === EXPIRE_PATH && gateway-- > 0 ? response(502) : response(200, { idleSeconds: TIMEOUT })));
    t.clock.now += (TIMEOUT + 1) * 1000;
    t.c.tick();
    await settle();
    t.timers.shift()!();
    await settle();
    expect(t.calls.filter((p) => p === EXPIRE_PATH)).toHaveLength(2);
  });

  test('서버가 받은 답은 실패라도 다시 보내지 않는다 — 되풀이하는 요청이 세션을 살린다', async () => {
    const t = await started((p) => (p === EXPIRE_PATH ? response(500) : response(200, { idleSeconds: TIMEOUT })));
    t.clock.now += (TIMEOUT + 1) * 1000;
    t.c.tick();
    await settle();
    expect(t.calls.filter((p) => p === EXPIRE_PATH)).toHaveLength(1);
    expect(t.timers).toHaveLength(0);
  });

  test('같은 계정의 새 로그인에 밀려났으면 끊는 요청 없이 그 까닭으로 끝나고, 다른 탭에도 그 까닭을 적는다', async () => {
    let pushedOut = false;
    const t = await started((p) => (p !== EXTEND_PATH ? response(204)
      : pushedOut ? response(401, { code: 'auth.signedInElsewhere' }) : response(200, { idleSeconds: TIMEOUT })));
    pushedOut = true;
    await t.c.extend();
    expect(t.c.view()).toMatchObject({ state: 'expired', elsewhere: true });
    expect(t.calls).toEqual([EXTEND_PATH]);
    expect(t.stored.get(ENDED_BY_KEY)).toBe('LOGGED_IN_ELSEWHERE');
  });

  test('다른 탭이 끝냈으면 이 탭은 화면만 바꾸고 서버에 다시 보내지 않는다', async () => {
    const t = await started();
    t.c.onStorage(EXPIRED_KEY, String(t.clock.now));
    expect(t.c.expired).toBe(true);
    expect(t.calls).toEqual([]);
  });
});

describe('서버의 세션이 화면보다 먼저 끝나지 않는다', () => {
  test('연장 요청 뒤 1분 안에 이어진 입력도 알린다', async () => {
    const t = await started();
    t.clock.now = START + 61_000;
    t.c.touch(); // 연장 요청이 나간다
    t.clock.now = START + 120_000;
    t.c.touch(); // 1분이 안 지나 보내지 않는다
    runUntilClockEnds(t);
  });

  test('다른 탭의 입력은 이 탭의 연장 요청으로 치지 않는다', async () => {
    const t = await started();
    t.clock.now = START + 59_000;
    t.c.onStorage(LAST_KEY, String(t.clock.now)); // 다른 탭이 입력만 하고 연장 요청은 보내지 않았다
    runUntilClockEnds(t);
  });

  test('입력이 없으면 화면이 혼자 연장 요청을 보내지 않는다', async () => {
    const t = await started();
    runUntilClockEnds(t);
    expect(t.calls).toEqual([EXPIRE_PATH]);
  });

  test('다른 탭의 연장 요청 시각은 이 탭도 받는다', async () => {
    const t = await started();
    t.clock.now = START + 30_000;
    t.c.onStorage(KEEPALIVE_KEY, String(t.clock.now));
    t.clock.now = START + 70_000;
    t.c.touch(); // 다른 탭이 40초 전에 보냈다 — 1분이 안 지나 보내지 않는다
    expect(t.calls).toEqual([]);
  });
});

describe('첫 연장 요청이 실패한 화면', () => {
  // 연결 끊김 한 번, 서버의 실패 답 한 번 뒤에 한도를 답하는 서버.
  function restarting() {
    let sent = 0;
    return load((p) => {
      if (p !== EXTEND_PATH) return response(204);
      sent += 1;
      if (sent === 1) throw new TypeError('Failed to fetch');
      return sent === 2 ? response(503) : response(200, { idleSeconds: TIMEOUT });
    });
  }

  test('답을 얻을 때까지 다시 묻고, 그 사이의 마지막 입력부터 센다', async () => {
    const t = restarting();
    const on = t.c.start();
    await settle();
    t.clock.now = START + 10_000;
    t.c.touch();
    expect(t.calls).toEqual([EXTEND_PATH]); // 입력은 세기만 한다
    t.clock.now = START + 60_000;
    t.timers.shift()!();
    await settle();
    expect(t.c.running).toBe(false);
    t.timers.shift()!();
    expect(await on).toBe(true);
    expect(t.timers).toHaveLength(0);
    expect(t.c.view().left).toBe(TIMEOUT - 50);
    t.clock.now = START + 10_000 + TIMEOUT * 1000;
    t.c.tick();
    expect(t.c.expired).toBe(true);
    expect(t.calls.at(-1)).toBe(EXPIRE_PATH);
  });

  test('기다리는 사이 다른 탭이 끝냈으면 더 묻지 않는다 — 다시 묻는 요청이 새 로그인의 세션을 늘리지 않게', async () => {
    const t = restarting();
    const on = t.c.start();
    await settle();
    t.c.onStorage(EXPIRED_KEY, String(t.clock.now));
    t.timers.shift()!();
    expect(await on).toBe(false);
    expect(t.calls).toEqual([EXTEND_PATH]);
  });
});

describe('안내 창', () => {
  test('만료 5분 전에 알리고, 그보다 짧은 세션은 절반에서 알린다', async () => {
    const t = await started();
    t.clock.now += (TIMEOUT - 301) * 1000;
    t.c.tick();
    expect(t.c.view().state).toBe('active');
    t.clock.now += 2000;
    t.c.tick();
    expect(t.c.view().state).toBe('warn');

    const short = load((p) => (p === EXTEND_PATH ? response(200, { idleSeconds: 300 }) : response(204)));
    await short.c.start();
    expect(short.c.warnSeconds).toBe(150);
  });

  test('서버가 한도를 말하지 않으면 시계가 서지 않는다', async () => {
    const t = load(() => response(404));
    expect(await t.c.start()).toBe(false);
    expect(t.c.running).toBe(false);
  });
});
