import { useEffect, useRef } from 'react';
import type { Screen } from '../screen/situation';
import { plainTags } from './chat/personTags';
import { isRetracted, type Row, type SessionState } from './reducer';
import { isSilent } from './turnRows';
import type { AgentMessageEntry, UserMessageEntry } from './types';

// 스쳐 지나간 것보다는 길다 — 한 줄짜리 답도 이만큼은 서 있어야 뜬 것이다.
const SEEN_MIN_MS = 1000;
// 긴 답은 골라 읽는다 — 글자 수대로 끝없이 늘리면 본 답이 지나간 것으로 남는다.
const SEEN_MAX_MS = 5000;
// 훑어 읽는 빠르기(1초에 25자쯤). 서너 줄이면 최대에 닿는다.
const MS_PER_CHAR = 40;
const LOOK_EVERY_MS = 500;
// 답이나 화면의 이만큼이 그 답이어야 보고 있는 것이다.
const IN_VIEW = 0.5;
const MAX_TOLD = 5;
const QUESTION_MAX = 120;

/** 그 턴의 답이 선 줄 — 도는 턴에서는 마지막 줄만 답일 수 있다. 그 뒤에 도구를 불렀으면 하던 중의 말이다. */
export function answerRow(entries: Row[], workflowId: string, running: boolean): Row | undefined {
  const mine = entries.filter((r) => r.workflowId === workflowId && !isRetracted(r) && !isSilent(r));
  const last = mine.filter((r) => r.entry.type === 'agentMessage' && (r.entry as AgentMessageEntry).phase !== 'commentary').at(-1);
  return running && last !== mine.at(-1) ? undefined : last;
}

/** 그 턴에서 사람이 한 말 — 소식이나 앱이 연 말은 아니다. */
export const askedRow = (entries: Row[], workflowId: string): Row | undefined => entries.find((r) => r.workflowId === workflowId
  && !isRetracted(r) && r.entry.type === 'userMessage' && (r.entry as UserMessageEntry).origin === undefined);

/** 그 줄이 지금 눈앞에 있는가 — 스크롤에 밀렸거나 다른 것(폰의 Canvas·창)에 덮였으면 아니다. */
export function inView(el: Element): boolean {
  const box = el.getBoundingClientRect();
  if (box.height === 0) return false;
  let top = 0;
  let bottom = window.innerHeight;
  for (let up = el.parentElement; up !== null; up = up.parentElement) {
    if (!/auto|scroll|hidden|clip/.test(getComputedStyle(up).overflowY)) continue;
    const frame = up.getBoundingClientRect();
    top = Math.max(top, frame.top);
    bottom = Math.min(bottom, frame.bottom);
  }
  const from = Math.max(top, box.top);
  const to = Math.min(bottom, box.bottom);
  if (to - from < Math.min(box.height, bottom - top) * IN_VIEW) return false;
  const over = document.elementFromPoint(box.left + box.width / 2, (from + to) / 2);
  return over === null || el.contains(over);
}

/**
 * 이 화면이 열려 있는 동안 끝난, 사람이 물은 것의 답 가운데 화면에 제대로 서지 못하고 지나간 것을 말하는 함수. 이 화면의 메모리에만 있다 —
 * 다시 열면 잊는다. 다시 그리게 하지 않는다.
 */
export function usePassedAnswers(state: SessionState, caughtUp: boolean): () => Screen['passedAnswers'] {
  const now = useRef(state);
  now.current = state;
  // 턴 → 답이 눈앞에 선 시간과, 끝난 것이 이 화면에 닿은 때.
  const followed = useRef(new Map<string, { ms: number; endedAt?: number }>());
  const known = useRef<Set<string> | null>(null);
  const { workflowId, entries } = state;
  useEffect(() => {
    if (!caughtUp) return;
    if (known.current === null) {
      known.current = new Set(entries.map((r) => r.workflowId));
      if (workflowId !== null) followed.current.set(workflowId, { ms: 0 });
    }
    // 새 턴은 줄로 찾는다 — 끊겼다 이어지면 시작부터 끝까지가 한 번에 와서 도는 것이 보이지 않는다. 앞에 붙는 지난 대화에는 닿지 않는다.
    const from = entries.map((r) => known.current!.has(r.workflowId)).lastIndexOf(true) + 1;
    for (const { workflowId: id } of entries.slice(from)) if (!followed.current.has(id)) followed.current.set(id, { ms: 0 });
    followed.current.forEach((turn, id) => {
      known.current!.add(id);
      turn.endedAt = id === workflowId ? undefined : turn.endedAt ?? Date.now();
    });
  }, [caughtUp, workflowId, entries]);

  useEffect(() => {
    const timer = setInterval(() => {
      if (followed.current.size === 0 || document.visibilityState === 'hidden' || !document.hasFocus()) return;
      const rows = [...document.querySelectorAll<HTMLElement>('[data-row]')];
      for (const [id, turn] of followed.current) {
        const answer = answerRow(now.current.entries, id, id === now.current.workflowId);
        // 소식이 연 턴과 답 없이 끝난 턴은 지나갈 답이 없다.
        if (turn.endedAt !== undefined && (answer === undefined || askedRow(now.current.entries, id) === undefined)) {
          followed.current.delete(id);
          continue;
        }
        if (answer === undefined || !rows.some((el) => el.dataset.row === answer.key && inView(el))) continue;
        turn.ms += LOOK_EVERY_MS;
        const needs = Math.min(SEEN_MAX_MS, Math.max(SEEN_MIN_MS, (answer.entry as AgentMessageEntry).text.length * MS_PER_CHAR));
        if (turn.endedAt !== undefined && turn.ms >= needs) followed.current.delete(id);
      }
    }, LOOK_EVERY_MS);
    return () => clearInterval(timer);
  }, []);

  return () => {
    const passed = [...followed.current].flatMap(([id, { endedAt }]) => {
      const { entries } = now.current;
      const asked = askedRow(entries, id);
      if (endedAt === undefined || asked === undefined || answerRow(entries, id, false) === undefined) return [];
      return [{ id, question: plainTags((asked.entry as UserMessageEntry).text).trim().slice(0, QUESTION_MAX), secondsAgo: Math.round((Date.now() - endedAt) / 1000) }];
    });
    return passed.length === 0 ? undefined : passed.slice(-MAX_TOLD);
  };
}
