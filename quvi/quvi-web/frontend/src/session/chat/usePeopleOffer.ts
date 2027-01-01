import { useEffect, useRef, useState } from 'react';
import { t } from '../../i18n';
import { findPeople } from '../../messages/api';
import type { Member } from '../types';

const FIND_AFTER_MS = 150;
const OFFERED = 8;

/** `@` 뒤에 친 것으로 고를 수 있는 하나. */
export interface Offered extends Member {
  /** 이 사람을 찾는 다른 이름 — 배포가 별칭으로 정한 것(예: GitHub ID). */
  also?: string[];
  /** 이 대화나 방의 참가자다. */
  here?: boolean;
}

/** 커서 앞이 `@친 글` 이면 그 글 — 메일 전체를 쳐도 된다. 메일이나 주소 속의 `@` 는 태그가 아니다. */
export function tagQuery(before: string): string | undefined {
  return /(?:^|[^A-Za-z0-9\uAC00-\uD7A3._%+\-@/])@([^\s@]{0,40}(?:@[^\s@]{0,60})?)$/.exec(before)?.[1];
}

export function memberName(member: Member): string {
  return member.name ?? t('session.author.unknown');
}

const fold = (text: string) => text.toLowerCase();

function rank(m: Offered, q: string): number {
  const name = fold(memberName(m));
  const ids = m.kind === 'agent' ? [] : [fold(m.id), fold(m.id.split('@')[0]), ...(m.also ?? []).map(fold)];
  if (name === q || ids.includes(q)) return 0;
  if (name.startsWith(q) || ids.some((id) => id.startsWith(q))) return 1;
  if (name.includes(q)) return 2;
  return ids.some((id) => id.includes(q)) ? 3 : 4;
}

/** 에이전트, 참가자, 나머지 사람의 순서이고 그 안에서는 온전히 같은 것과 앞이 같은 것이 먼저다. */
export function offered(members: Offered[], found: Offered[], query: string): Offered[] {
  const q = fold(query);
  const all = new Map(found.map((m) => [m.id, m]));
  members.forEach((m) => all.set(m.id, { ...m, also: m.also ?? all.get(m.id)?.also, here: true }));
  const group = (m: Offered) => (m.kind === 'agent' ? 0 : m.here ? 1 : 2);
  return [...all.values()].filter((m) => rank(m, q) < 4)
    .sort((a, b) => group(a) - group(b) || rank(a, q) - rank(b, q) || memberName(a).localeCompare(memberName(b))).slice(0, OFFERED);
}

/** `query` 로 고를 수 있는 것 — 참가자는 곧바로, 나머지 사람은 서버에서 찾는 대로. 서버가 답하지 못하면 참가자만이다. */
export function usePeopleOffer(members: Member[], query: string | undefined): Offered[] {
  const [found, setFound] = useState<Offered[]>([]);
  const asked = useRef(new Set<string>());
  useEffect(() => {
    const q = query === undefined ? undefined : fold(query);
    if (q === undefined || asked.current.has(q)) return;
    const timer = setTimeout(() => {
      asked.current.add(q);
      findPeople(q).then(
        (people) => setFound((had) => [...new Map([...had, ...people.map((p): Offered => ({ ...p, kind: 'person' }))].map((p) => [p.id, p])).values()]),
        () => asked.current.delete(q),
      );
    }, FIND_AFTER_MS);
    return () => clearTimeout(timer);
  }, [query]);
  return query === undefined ? [] : offered(members, found, query);
}
