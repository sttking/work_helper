import { useSyncExternalStore } from 'react';
import { usePersonalPrefs } from '../personal/prefs';

// 작업창이 열려 있나 — 넓은 화면의 여닫음은 이 브라우저에 남고, 폰에서는 화면을 덮는 것이라 이 문서 동안만이다.
const KEY = 'quvi.workPane';
export const PHONE = '(max-width: 767px)';
/** 작업창과 오른쪽 판이 함께 서서 대화가 이보다 좁아지면 작업창이 비켜 선다. */
export const CHAT_MIN_PX = 480;

interface State {
  phone: boolean;
  phoneOpen: boolean;
  /** 사람이 여닫은 것 — null 이면 아직 고르지 않았다. */
  chosen: boolean | null;
  /** 오른쪽 판에 자리를 내주고 접혀 있다 — 사람이 닫은 것이 아니라 남기지 않는다. */
  aside: boolean;
  /** 검색 칸에 커서를 달라고 한 횟수. */
  focusAsked: number;
}

function remembered(): boolean | null {
  try {
    const saved = window.localStorage.getItem(KEY);
    return saved === null ? null : saved === '1';
  } catch {
    return null;
  }
}

function isPhone(): boolean {
  return typeof window.matchMedia === 'function' && window.matchMedia(PHONE).matches;
}

const first = (): State => ({ phone: isPhone(), phoneOpen: false, chosen: remembered(), aside: false, focusAsked: 0 });
let state: State = first();
const listeners = new Set<() => void>();

function put(patch: Partial<State>): void {
  state = { ...state, ...patch };
  listeners.forEach((l) => l());
}

export function resetWorkPane(): void {
  state = first();
  listeners.forEach((l) => l());
}

export function openWorkPane(open: boolean): void {
  if (state.phone) {
    put({ phoneOpen: open });
    return;
  }
  try {
    window.localStorage.setItem(KEY, open ? '1' : '0');
  } catch {
    // 저장할 수 없는 브라우저는 이 문서 동안만이다.
  }
  put({ chosen: open, aside: false });
}

/** 작업창을 열고 검색 칸에 커서를 둔다. */
export function searchWork(): void {
  openWorkPane(true);
  put({ focusAsked: state.focusAsked + 1 });
}

export function stepAside(aside: boolean): void {
  if (state.aside !== aside) put({ aside });
}

/** 작업창이 오른쪽 판에 자리를 내주었는가 — 접히는 움직임이 끝나기 전에도 참이다. */
export function steppedAside(): boolean {
  return state.aside;
}

const onPhone = () => put({ phone: isPhone(), phoneOpen: false });
let watched: MediaQueryList | undefined;

function subscribe(listener: () => void): () => void {
  if (listeners.size === 0 && typeof window.matchMedia === 'function') {
    watched = window.matchMedia(PHONE);
    watched.addEventListener?.('change', onPhone);
  }
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
    if (listeners.size === 0) watched?.removeEventListener?.('change', onPhone);
  };
}

/** 고른 적이 없으면 켬은 닫힌 채, 끔은 열린 채다 — 끔에서는 끝난 일을 작업창에서 보기 때문이다. */
export function useWorkPane(): { open: boolean; phone: boolean; focusAsked: number } {
  const now = useSyncExternalStore(subscribe, () => state);
  const prefs = usePersonalPrefs();
  const wide = !now.aside && (now.chosen ?? (prefs.read && !prefs.defaultChat));
  return { open: now.phone ? now.phoneOpen : wide, phone: now.phone, focusAsked: now.focusAsked };
}
