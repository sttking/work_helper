import { forgetOnSignOut } from '../personal/signOutForgets';
import { sessionClock } from '../personal/sessionClock';
import { dropped, markReached, markUpdating, retryAfter, RETRY_WHILE_UPDATING_MS, unreachable } from '../shell/updating';

/**
 * The access token the screen sends to the agent. The sign-in session is an HttpOnly cookie the screen cannot read;
 * it is traded for a short access token, held only in this page's memory and renewed before it expires.
 */
const RENEW_BEFORE_MS = 30_000;

// 서버가 업데이트 중인 동안 다시 묻는 시간 — 그보다 길면 화면이 제 오류를 보인다(상단의 "업데이트 중"은 남는다).
const RETRY_FOR_MS = 60_000;

let held: { token: string; until: number } | null = null;
let pending: Promise<string | null> | null = null;
// 마지막 토큰 요청이 서버에 닿지 못했다 — 로그인 세션이 없는 것과 다르다.
let tokenUnreachable = false;

/** The current token, or null when there is no sign-in session. */
export function accessToken(): Promise<string | null> {
  // 자동 로그아웃 뒤에는 토큰을 받지 않는다 — 받는 요청이 서버의 로그인 세션을 다시 살린다.
  if (sessionClock.expired) return Promise.resolve(null);
  if (held && held.until - RENEW_BEFORE_MS > Date.now()) return Promise.resolve(held.token);
  if (!pending) {
    pending = (async () => {
      try {
        tokenUnreachable = false;
        const res = await fetch('/api/auth/token', { method: 'POST' });
        if (await unreachable(res)) {
          tokenUnreachable = true;
          markUpdating();
          return null;
        }
        if (!res.ok) return null;
        const body = (await res.json()) as { accessToken?: unknown; expiresIn?: unknown };
        if (typeof body.accessToken !== 'string') return null;
        const seconds = typeof body.expiresIn === 'number' ? body.expiresIn : 60;
        held = { token: body.accessToken, until: Date.now() + seconds * 1000 };
        return held.token;
      } catch (e) {
        if (dropped(e)) {
          tokenUnreachable = true;
          markUpdating();
        }
        return null;
      } finally {
        pending = null;
      }
    })();
  }
  return pending;
}

export function forgetToken(): void {
  held = null;
}

/**
 * The token a frame of the stream socket carries — a header cannot ride a socket, so each subscription names its own. `renew`
 * asks for a new one after the agent refused the held one. Null when there is none: a sign-in lost sends the person to sign in
 * as {@link authFetch} does, and a server that cannot be reached is not a lost sign-in.
 */
export async function socketToken(renew = false): Promise<string | null> {
  if (renew) forgetToken();
  const token = await accessToken();
  if (token) return token;
  if (tokenUnreachable) return null;
  if (sessionClock.running || sessionClock.expired) void sessionClock.check();
  else goToSignIn();
  return null;
}

/** There is no sign-in session here. False while the server cannot be reached, which says nothing of it. */
export async function signedOut(): Promise<boolean> {
  return (await accessToken()) === null && !tokenUnreachable;
}

/** Where sign-in sends the person back to: this screen. */
export function signInPath(): string {
  const here = `${window.location.pathname}${window.location.search}`;
  return `/login?returnTo=${encodeURIComponent(here)}`;
}

/**
 * `chosen`: the person signed out. The address says so (`logout`): the desktop app's sign-in screen says it too, and an app from
 * before that screen does not open the browser at once — its own sign-in would sign the app straight back in.
 */
export function goToSignIn(chosen = false): void {
  if (chosen) forgetOnSignOut();
  window.location.assign(chosen ? `${signInPath()}&logout=1` : signInPath());
}

/**
 * `fetch` to the agent with the access token. A 401 means the token ran out or the account was closed: the token is
 * fetched once more, and if there is still none the person goes to sign in. While the server cannot be reached (an
 * update restarts it), a GET is asked again at a short interval for up to a minute; any other method is sent once.
 */
export async function authFetch(input: string, init: RequestInit = {}): Promise<Response> {
  if (sessionClock.expired) throw new TypeError('session expired');
  // 읽기만 다시 보낸다 — 쓰기는 닿았는지 모르는 채 두 번 갈 수 있다.
  const again = (init.method ?? 'GET').toUpperCase() === 'GET';
  const started = Date.now();
  for (;;) {
    let res: Response;
    try {
      res = await withToken(input, init);
    } catch (e) {
      if (!dropped(e, init.signal)) throw e;
      markUpdating();
      if (!again || Date.now() - started >= RETRY_FOR_MS) throw e;
      await retryAfter(RETRY_WHILE_UPDATING_MS, init.signal);
      continue;
    }
    if (!(await unreachable(res)) && !(res.status === 401 && tokenUnreachable)) {
      markReached();
      return res;
    }
    markUpdating();
    if (!again || Date.now() - started >= RETRY_FOR_MS) return res;
    await retryAfter(RETRY_WHILE_UPDATING_MS, init.signal);
  }
}

async function withToken(input: string, init: RequestInit): Promise<Response> {
  const send = async (token: string | null) => {
    const headers = new Headers(init.headers);
    if (token) headers.set('Authorization', `Bearer ${token}`);
    return fetch(input, { ...init, headers });
  };
  const res = await send(await accessToken());
  if (res.status !== 401) return res;
  forgetToken();
  const again = await accessToken();
  if (!again) {
    // 토큰을 못 받은 것이 서버에 닿지 못해서라면 로그인이 풀린 것이 아니다 — 부른 쪽이 다시 묻는다.
    if (tokenUnreachable) return res;
    // 자동 로그아웃 시계가 선 화면은 만료 화면이 로그인으로 안내한다.
    if (sessionClock.running || sessionClock.expired) void sessionClock.check();
    else goToSignIn();
    return res;
  }
  return send(again);
}
