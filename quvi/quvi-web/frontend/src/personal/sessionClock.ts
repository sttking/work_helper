import { forgetOnSignOut } from './signOutForgets';

/**
 * 자동 로그아웃 시계 — 쓰지 않은 시간은 이 화면이 센다. 서버의 로그인 세션은 토큰을 새로 받을 때마다(화면이 저절로 보내는 요청도)
 * 연장되므로 그것만으로 끝없이 산다. 그래서 사람의 입력(누르기·키·휠·터치)만 "씀"으로 세고, 그 사이 서버 세션이 먼저 끝나지 않게
 * 입력이 있으면 1분에 한 번 연장 요청을 보낸다. 시간이 다 되면 이 화면이 서버 세션을 끝낸다.
 *
 * 계약: 마지막 입력 시각과 마지막 연장 요청 시각은 탭 사이에 localStorage 로 나눈다 — 한 탭에서 쓰거나 연장하면 다른 탭의 시계도
 * 되돌아가고, 한 탭이 끝나면 다른 탭도 만료 화면이 된다. 열쇠 이름은 web_quvi 의 것 그대로다.
 */

const START_RETRY_MS = 1000;
const START_RETRY_MAX_MS = 30 * 1000;
const END_RETRY_MS = 1000;
const END_RETRY_MAX_MS = 30 * 1000;
const KEEPALIVE_MS = 60 * 1000;
const STORE_MS = 5 * 1000;

export const LAST_KEY = 'quviSessionLastActivity';
export const EXPIRED_KEY = 'quviSessionExpired';
// 끝난 까닭 — 같은 계정의 더 새 로그인에 밀려났으면 ELSEWHERE. 다른 탭이 EXPIRED_KEY 보다 먼저 읽도록 앞서 적는다.
export const ENDED_BY_KEY = 'quviSessionEndedBy';
export const KEEPALIVE_KEY = 'quviSessionLastKeepalive';
const ELSEWHERE = 'LOGGED_IN_ELSEWHERE';
const ELSEWHERE_CODE = 'auth.signedInElsewhere';

export const EXTEND_PATH = '/api/auth/session/extend';
export const EXPIRE_PATH = '/api/auth/session/expire';
export const LOGOUT_PATH = '/api/auth/logout';

export type ClockState = 'active' | 'warn' | 'expired';

export interface ClockView {
  state: ClockState;
  /** 남은 초. 끝났으면 0. */
  left: number;
  /** 안내 창을 × 로 닫았다 — 다음 입력까지 다시 띄우지 않는다. */
  dismissed: boolean;
  elsewhere: boolean;
}

export interface ClockEnv {
  now: () => number;
  post: (path: string) => Promise<Response>;
  storage: Pick<Storage, 'getItem' | 'setItem'> | null;
  setTimeout: (fn: () => void, ms: number) => unknown;
}

const browserEnv = (): ClockEnv => ({
  now: () => Date.now(),
  post: (path) => fetch(path, { method: 'POST' }),
  storage: (() => {
    try {
      return window.localStorage;
    } catch {
      return null;
    }
  })(),
  setTimeout: (fn, ms) => window.setTimeout(fn, ms),
});

export class SessionClock {
  /** 쉬는 한도(초). 0 이면 시계가 없다 — 서버가 알려 주기 전이거나 알려 주지 못한 배포. */
  timeout = 0;
  private warnAt = 0;
  private lastActivity: number;
  private lastStored = 0;
  private lastKeepalive: number;
  private state: ClockState = 'active';
  private dismissed = false;
  private elsewhere = false;
  /** 이 탭이 로그아웃으로 떠나는 중 — 만료 화면을 그리지 않는다. */
  leaving = false;
  private listeners = new Set<(view: ClockView) => void>();
  private onExtended: () => void = () => {};

  constructor(private readonly env: ClockEnv = browserEnv()) {
    this.lastActivity = env.now();
    this.lastKeepalive = env.now();
  }

  /**
   * 서버에 한도를 묻고(이 연장 요청이 첫 화면을 연 "씀"이다) 시계를 건다. 서버가 한도를 말하지 않으면 시계는 서지 않는다.
   * 서버에 닿지 못했거나 서버가 실패(5xx)로 답했으면 답을 얻을 때까지 다시 묻는다 — 시계 없이 남으면 열어 둔 화면이 끝나지 않는다.
   * `onExtended` 는 사람이 고른 연장이 서버에 닿았을 때 — 화면은 토스트를 띄운다.
   */
  async start(onExtended: () => void = () => {}): Promise<boolean> {
    this.onExtended = onExtended;
    this.lastActivity = this.env.now();
    const res = await this.firstAnswer();
    // 답을 기다리는 사이 다른 탭이 끝냈거나 이 탭이 로그아웃했다.
    if (!res || this.expired) return false;
    if (res.status === 401) {
      await this.expireFrom(res);
      return true;
    }
    if (!res.ok) return false;
    const body = (await res.json().catch(() => ({}))) as { idleSeconds?: unknown };
    const seconds = typeof body.idleSeconds === 'number' ? body.idleSeconds : 0;
    if (seconds <= 0) return false;
    this.timeout = seconds;
    // 만료 5분 전에 알린다. 그보다 짧은 세션은 절반에서 — 알리자마자 끝나지 않게.
    this.warnAt = Math.min(300, Math.floor(seconds / 2));
    // 쉰 시간은 답이 온 때가 아니라 마지막 입력부터 센다 — 다시 묻는 요청은 "씀"이 아니다.
    this.store(this.lastActivity);
    this.storeKeepalive(this.env.now());
    this.tick();
    return true;
  }

  private async firstAnswer(): Promise<Response | null> {
    for (let wait = START_RETRY_MS; !this.expired; wait = Math.min(wait * 2, START_RETRY_MAX_MS)) {
      const res = await this.env.post(EXTEND_PATH).catch(() => null);
      if (res && res.status < 500) return res;
      await new Promise<void>((resolve) => {
        this.env.setTimeout(resolve, wait);
      });
    }
    return null;
  }

  view(): ClockView {
    return { state: this.state, left: this.state === 'expired' ? 0 : this.remaining(), dismissed: this.dismissed, elsewhere: this.elsewhere };
  }

  get running(): boolean {
    return this.timeout > 0;
  }

  /** 끝난 뒤에는 화면의 요청을 서버로 보내지 않는다 — 토큰을 새로 받는 요청이 끝내는 요청보다 먼저 닿으면 세션을 살린다. */
  get expired(): boolean {
    return this.state === 'expired';
  }

  get warnSeconds(): number {
    return this.warnAt;
  }

  subscribe(fn: (view: ClockView) => void): () => void {
    this.listeners.add(fn);
    fn(this.view());
    return () => this.listeners.delete(fn);
  }

  // ---- 쓰기 ----

  /** 사람의 입력 하나. 안내 창이 떠 있는 동안의 누르기는 부르는 쪽이 거른다(창의 단추가 받는다). */
  touch(): void {
    if (this.state === 'expired') return;
    const now = this.env.now();
    this.lastActivity = now;
    if (now - this.lastStored > STORE_MS) this.store(now);
    if (!this.running) return;
    if (now - this.lastKeepalive > KEEPALIVE_MS) this.keepalive(now);
    if (this.state === 'warn' || this.dismissed) {
      this.dismissed = false;
      if (this.state === 'warn') this.state = 'active';
      this.notify();
    }
  }

  async extend(): Promise<boolean> {
    if (this.state === 'expired') return false;
    try {
      const res = await this.env.post(EXTEND_PATH);
      if (res.status === 401) {
        await this.expireFrom(res);
        return false;
      }
      if (!res.ok) return false;
    } catch {
      return false;
    }
    const now = this.env.now();
    this.lastActivity = now;
    this.storeKeepalive(now);
    this.store(now);
    this.dismissed = false;
    if (this.state === 'warn') this.state = 'active';
    this.onExtended();
    this.tick();
    return true;
  }

  /** × — 연장하지 않고 안내 창만 닫는다. 다음 입력이 시계를 되감고 창을 다시 띄울 수 있게 한다. */
  dismiss(): void {
    this.dismissed = true;
    this.notify();
  }

  /** 사람이 고른 로그아웃(안내 창의 [로그아웃]) — 이 탭은 만료 화면으로, 서버에는 로그아웃으로 남는다. */
  signOutHere(): void {
    forgetOnSignOut();
    this.expire(false, true, false);
  }

  /**
   * 셸이 직접 끝내는 로그아웃(레일의 로그아웃 단추) 직전 — 끊는 요청은 셸이 보낸다. 이 탭은 곧 로그인 화면으로 가므로 만료 화면은
   * 그리지 않고(`leaving`), 다른 탭에는 알린다 — 안 그러면 닫힌 세션 위에서 시계와 [연장]이 남는다.
   */
  markSignedOut(): void {
    if (this.leaving) return;
    this.leaving = true;
    forgetOnSignOut();
    this.state = 'expired';
    this.write(ENDED_BY_KEY, '');
    this.write(EXPIRED_KEY, String(this.env.now()));
    this.notify();
  }

  /** 화면의 요청이 401 을 받았다 — 401 하나만 보고 끝내지 않고 연장 요청으로 한 번 확인한다(다른 사유의 401 로 화면을 덮지 않게). */
  async check(): Promise<void> {
    if (this.state === 'expired' || !this.running) return;
    try {
      const res = await this.env.post(EXTEND_PATH);
      if (res.status === 401) await this.expireFrom(res);
    } catch {
      // 연결이 잠깐 끊긴 것은 다음 입력이 다시 본다.
    }
  }

  // ---- 시계 ----

  tick(): void {
    if (this.state !== 'expired' && this.running) {
      // 1분에 한 번으로 줄인 연장 요청 뒤의 입력은 서버가 아직 모른다 — 서버 쪽 남은 시간이 안내 시간에 닿으면 그 입력을 알린다.
      // 입력이 없었으면 보내지 않으니 화면이 세션을 혼자 살리지는 않는다.
      const now = this.env.now();
      if (this.lastActivity > this.lastKeepalive && this.timeout - (now - this.lastKeepalive) / 1000 <= this.warnAt) this.keepalive(now);
      const left = this.remaining();
      if (left <= 0) {
        this.expire(false, false, false);
        return;
      }
      this.state = left <= this.warnAt ? 'warn' : 'active';
    }
    this.notify();
  }

  /** 다른 탭이 localStorage 에 적은 것. */
  onStorage(key: string | null, value: string | null): void {
    if (!value) return;
    if (key === LAST_KEY) {
      const other = Number(value);
      if (other > this.lastActivity) {
        this.lastActivity = other;
        this.dismissed = false;
        this.tick();
      }
    } else if (key === KEEPALIVE_KEY) {
      this.lastKeepalive = Math.max(this.lastKeepalive, Number(value));
    } else if (key === EXPIRED_KEY) {
      this.expire(true, false, this.read(ENDED_BY_KEY) === ELSEWHERE);
    }
  }

  // ---- 끝내기 ----

  // fromOtherTab: 다른 탭이 이미 서버 세션을 닫고 알려 온 것 — 이 탭은 화면만 바꾼다.
  // byPerson: 사람이 고른 로그아웃. 아니면 쓰지 않아 끝난 것이라 Audit Log 에 만료로 남게 따로 알린다.
  // elsewhere: 같은 계정의 더 새 로그인에 밀려 서버가 이미 끝냈다 — 끊는 요청을 보내지 않고 그 까닭을 띄운다.
  private expire(fromOtherTab: boolean, byPerson: boolean, elsewhere: boolean): void {
    if (this.state === 'expired') return;
    this.state = 'expired';
    this.elsewhere = elsewhere;
    if (!fromOtherTab) {
      if (!elsewhere) void this.endServerSession(byPerson ? LOGOUT_PATH : EXPIRE_PATH);
      this.write(ENDED_BY_KEY, elsewhere ? ELSEWHERE : '');
      this.write(EXPIRED_KEY, String(this.env.now()));
    }
    this.notify();
  }

  private async expireFrom(res: Response): Promise<void> {
    const body = (await res.json().catch(() => null)) as { code?: unknown } | null;
    this.expire(false, false, body?.code === ELSEWHERE_CODE);
  }

  // 끊는 요청이 서버에 닿지 못하면(연결 끊김, 앞단의 502·503·504) 서버 세션은 산 채로 남는다 — 닿을 때까지 다시 보낸다.
  // 서버가 받은 답은 무엇이든 다시 보내지 않는다.
  private endServerSession(path: string): Promise<void> {
    return new Promise((resolve) => {
      const send = (wait: number) => {
        this.env.post(path).then((res) => res.status < 502 || res.status > 504, () => false).then((reached) => {
          if (reached) resolve();
          else this.env.setTimeout(() => send(Math.min(wait * 2, END_RETRY_MAX_MS)), wait);
        });
      };
      send(END_RETRY_MS);
    });
  }

  private keepalive(now: number): void {
    this.storeKeepalive(now);
    this.env.post(EXTEND_PATH).then((res) => {
      if (res.status === 401) void this.expireFrom(res);
    }, () => {
      // 연결이 잠깐 끊긴 것은 다음 입력이 다시 보낸다.
    });
  }

  private remaining(): number {
    return Math.max(0, Math.ceil(this.timeout - (this.env.now() - this.lastActivity) / 1000));
  }

  private store(now: number): void {
    this.lastStored = now;
    this.write(LAST_KEY, String(now));
  }

  // 서버 세션이 마지막으로 연장된 시각 — 다른 탭은 이것을 입력 시각에서 짐작하지 않고 이 값만 받는다.
  private storeKeepalive(now: number): void {
    this.lastKeepalive = now;
    this.write(KEEPALIVE_KEY, String(now));
  }

  private write(key: string, value: string): void {
    try {
      this.env.storage?.setItem(key, value);
    } catch {
      // 저장소가 막힌 브라우저는 탭마다 센다.
    }
  }

  private read(key: string): string {
    try {
      return this.env.storage?.getItem(key) ?? '';
    } catch {
      return '';
    }
  }

  private notify(): void {
    const view = this.view();
    this.listeners.forEach((fn) => {
      try {
        fn(view);
      } catch {
        // 듣는 쪽 오류가 시계를 멈추지 않게.
      }
    });
  }
}

/** 이 문서의 시계 하나 — 셸과 사용자 모달이 같은 것을 읽는다. */
export const sessionClock = new SessionClock();
