import { useCallback, useSyncExternalStore } from 'react';
import { holdsUnsent } from '../desktop/unsent';
import type { IssuedValue } from './api';
import type { SessionCard } from './types';

/** 답한 카드와, 그 쓰기가 만든 한 번 보일 값. */
export interface IssuedCard {
  item: SessionCard;
  values: IssuedValue[];
}

// 값은 승인의 응답에만 실려 와 다시 읽을 곳이 없다 — 카드가 다시 그려지거나 다른 화면에 다녀와도 남도록 컴포넌트 밖에 둔다. 이 탭의
// 메모리에만 둔다: 브라우저 저장소에 적으면 한 번 보일 값이 아니다.
const held = new Map<string, IssuedCard[]>();
const listeners = new Set<() => void>();
const NONE: IssuedCard[] = [];

const same = (a: SessionCard, b: SessionCard) => a.sessionId === b.sessionId && a.workflowId === b.workflowId && a.card.id === b.card.id;

function set(place: string, list: IssuedCard[]) {
  if (list.length === 0) held.delete(place);
  else held.set(place, list);
  listeners.forEach((l) => l());
}

// 앱이 새 버전으로 스스로 넘어가면 이 메모리도 사라진다.
holdsUnsent(() => held.size > 0);

/** `place` 는 카드에 답한 화면의 대화나 방의 id — 기본 채팅에서 답한 다른 대화의 카드는 기본 채팅의 것이다. */
export const issuedCards = {
  hold(place: string, item: SessionCard, values: IssuedValue[]) {
    set(place, [...(held.get(place) ?? NONE), { item, values }]);
  },
  taken(place: string, item: SessionCard) {
    set(place, (held.get(place) ?? NONE).filter((c) => !same(c.item, item)));
  },
  /** 시험이 서로의 값을 보지 않게 한다. */
  reset() {
    held.clear();
    listeners.forEach((l) => l());
  },
};

const subscribe = (listener: () => void) => {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
};

export function useIssuedCards(place: string): IssuedCard[] {
  return useSyncExternalStore(subscribe, useCallback(() => held.get(place) ?? NONE, [place]));
}
