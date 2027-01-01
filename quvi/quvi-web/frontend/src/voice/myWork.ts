import { useCallback, useEffect, useRef, useState } from 'react';
import { listSessions, listToCheck, listWaitingCards } from '../session/api';
import { askedOf } from '../session/cardWords';
import type { SessionCard, SessionSummary } from '../session/types';
import { useSoonChanged } from '../session/useSoonChanged';
import { workStateOf } from '../session/WorkLine';
import { useHome, type Home } from '../shell/home';
import { toCheckName } from '../shell/useSessions';

// What runs, what ended and what waits for the person, over all their sessions, for a person who has the console behind another window.

export interface Waits {
  kind: 'approvals' | 'questions' | 'both';
  count: number;
  /** The one that has waited longest: what it asks, and the session in which it is answered. */
  first: { text: string; sessionId: string };
}

export interface MyWork {
  running: SessionSummary[];
  ended: SessionSummary[];
  waits: Waits | null;
}

/** What a turn does now comes with no signal. */
const DOING_MS = 5_000;
/** The re-read that makes up for a missed signal, as the list of sessions does it. */
const POLL_MS = 20_000;
/** Work that ended longer ago is no news. */
const NEWS_MS = 30 * 60_000;

const startedLast = (a: SessionSummary, b: SessionSummary) => (b.startedAt ?? 0) - (a.startedAt ?? 0);
const endedLast = (a: SessionSummary, b: SessionSummary) => (b.endedAt ?? 0) - (a.endedAt ?? 0);

export function workOf(rows: SessionSummary[], at: number): Pick<MyWork, 'running' | 'ended'> {
  return {
    running: rows.filter((row) => workStateOf(row) === 'running').sort(startedLast),
    // Every answer of the default chat ends a turn there; that is talk, not work.
    ended: rows.filter((row) => !row.defaultChat && row.endedAt !== undefined && at - row.endedAt < NEWS_MS
      && ['completed', 'failed', 'interrupted'].includes(workStateOf(row) ?? '')).sort(endedLast),
  };
}

export function waitsOf(cards: SessionCard[], home: string): Waits | null {
  const waiting = cards.filter(({ card }) => card.type === 'question' || card.type === 'confirmation');
  if (waiting.length === 0) return null;
  const questions = waiting.filter(({ card }) => card.type === 'question').length;
  const [first] = waiting;
  return {
    kind: questions === 0 ? 'approvals' : questions === waiting.length ? 'questions' : 'both',
    count: waiting.length,
    // What another person's agent asks stands in the default chat.
    first: { text: askedOf(first.card) || first.about || '', sessionId: first.asked ? home : first.sessionId },
  };
}

async function readWaits(home: Home): Promise<Waits | null> {
  if (home.kind === 'chat') return waitsOf(await listWaitingCards(home.id), home.id);
  // Without a default chat no one place has all the cards: the sessions that wait are known, not what each asks.
  const rows = (await listToCheck()).filter((row) => row.why === 'waiting').sort((a, b) => a.at - b.at);
  return rows.length === 0 ? null : { kind: 'both', count: rows.length, first: { text: toCheckName(rows[0]), sessionId: rows[0].sessionId } };
}

/** Null until it was read. What cannot be read stands as it was. `isOn`: whether it is read at all. `isShown`: whether somebody looks at it now. */
export function useMyWork(isOn: boolean, isShown: boolean): MyWork | null {
  const home = useHome();
  const [work, setWork] = useState<Pick<MyWork, 'running' | 'ended'> | null>(null);
  const [waits, setWaits] = useState<Waits | null>(null);
  const [asked, setAsked] = useState(0);
  const again = useCallback(() => setAsked((n) => n + 1), []);
  useSoonChanged(isOn, again);
  // Also with the tab hidden: that is when this is looked at.
  const every = isShown && work?.running.length ? DOING_MS : POLL_MS;
  useEffect(() => {
    if (!isOn) return undefined;
    const poll = setInterval(again, every);
    return () => clearInterval(poll);
  }, [again, every, isOn]);

  const place = home.kind === 'chat' ? home.id : home.kind;
  const at = useRef(place);
  at.current = place;
  const sent = useRef(0);
  const shown = useRef({ work: 0, waits: 0 });
  useEffect(() => {
    if (!isOn) return;
    const mine = ++sent.current;
    // An answer that comes late does not cover a newer one.
    const isNews = (of: 'work' | 'waits') => {
      if (mine < shown.current[of]) return false;
      shown.current[of] = mine;
      return true;
    };
    listSessions().then((rows) => { if (isNews('work')) setWork(workOf(rows, Date.now())); }, () => undefined);
    if (home.kind !== 'pending') readWaits(home).then((now) => { if (at.current === place && isNews('waits')) setWaits(now); }, () => undefined);
    // `home` is another object at every reading of the same one.
  }, [asked, place, isOn, isShown]);
  return work && { ...work, waits };
}
