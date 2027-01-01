import {
  useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type KeyboardEvent, type MouseEvent, type ReactNode, type Ref, useImperativeHandle,
} from 'react';
import { t } from '../i18n';
import { Alert } from '../components/Alert';
import { Button } from '../components/Button';
import { Icon } from '../components/Icon';
import { showAlert } from '../components/Toast';
import { offerCards } from '../screen/cards';
import { describeFailure } from './failure';
import { answerQuestion, decide, decideAsk, listAnsweredCards, listWaitingCards, openAsk, passQuestion, type IssuedValue } from './api';
import { CardNo } from './CardNo';
import { askedOf, cardSays } from './cardWords';
import { followScreenLooks } from '../screen/looks';
import { pressedForVoice, START_VOICE } from '../voice/asked';
import { ConfirmationCard, confirmOutcome, type Decide } from './ConfirmationCard';
import { AnsweredQuestion } from './AnsweredQuestion';
import { QuestionView, type AnswerFn } from './QuestionView';
import { issuedCards, useIssuedCards } from './issued';
import { messageOutcome } from './MessageCard';
import type { CanvasState } from './canvas/CanvasPane';
import { linkify } from './chat/linkify';
import { SessionFile } from './SessionFile';
import { sessionPath } from './SessionList';
import type { Row } from './reducer';
import type { AgentMessageEntry, AskedBy, AskOpened, ConfirmationEntry, Entry, NoticeEntry, QuestionEntry, SessionCard } from './types';
import { SETTLING } from './settling';
import { dockStands } from './dock';
import { useSoonChanged } from './useSoonChanged';
import './waiting-cards.css';

// 놓친 신호를 메우는 다시 읽기 — 목록(useSessionList)과 같은 간격.
const POLL_MS = 20_000;
// 이만큼 기다려도 지난 사건이나 첫 읽기가 다 오지 않으면 아는 카드만이라도 세운다 — 못 보는 카드가 차례가 틀린 카드보다 나쁘다.
const FIRST_READ_MS = 3_000;
// 답이 받아들여져도 그 턴을 도는 서버가 카드를 닫기까지 잠시 걸린다. 그 뒤에도 기다린다고 읽히면 정말 기다리는 것이라 다시 세운다.
const CLOSING_MS = 5_000;
// 이 대화의 카드는 답이 대화에 서는 순간 함께 걷는다 — 먼저 걷으면 대화가 내려왔다가 다시 밀려 올라간다. 스트림이 이만큼 늦으면 먼저 걷는다.
const TOLD_MS = 700;
// 이보다 적게 움직인 것은 밀린 것이 아니다.
const MOVED_PX = 4;

/** 이 화면이 그릴 줄 아는 카드인가 — 새 서버가 다른 종류를 실어도 확인 카드로 잘못 그리지 않는다. */
const drawn = (item: SessionCard) => item.card.type === 'question' || item.card.type === 'confirmation';

/** 카드 하나의 이름 — 카드의 id 는 그 대화 안에서만 하나다(Codex 의 `elicitation-0` 은 대화마다 있다). */
const cardKey = (sessionId: string, workflowId: string, cardId: string | undefined) => `${sessionId} ${workflowId} ${cardId}`;
const keyOf = (item: SessionCard) => cardKey(item.sessionId, item.workflowId, item.card.id);

/** 답을 기다리는 모습의 줄인가 — 턴이 끝나 더는 기다리지 않는 것까지 든다. */
export function looksWaiting(entry: Entry): boolean {
  return entry.type === 'confirmation' ? (entry as ConfirmationEntry).state === 'waiting'
    : entry.type === 'question' && (entry as QuestionEntry).state === 'open';
}

/** 이 줄이 지금 사람을 기다리는가 — 끝난 턴의 카드는 답할 곳이 없다. 턴이 기다리지 않은 질문만 턴이 끝나도 남는다. */
export function waitsNow(row: Row, runningWorkflow: string | null): boolean {
  return looksWaiting(row.entry) && (row.workflowId === runningWorkflow
    || (row.entry.type === 'question' && (row.entry as QuestionEntry).async === true));
}

/**
 * 카드의 줄 — 차례는 서버가 준 그대로다. 이 대화 자신의 카드는 스트림이 더 새롭다: 스트림에서 끝난 것은 빼고, 서버의 목록에 아직 없는
 * 것은 방금 선 것이라 끝에 세운다.
 *
 * @param rows 이 대화의 줄 전부
 */
export function lineUp(served: SessionCard[], rows: readonly Row[], sessionId: string, runningWorkflow: string | null): SessionCard[] {
  const waiting = new Map<string, SessionCard>();
  const ended = new Set<string>();
  for (const row of rows) {
    if (row.entry.type !== 'question' && row.entry.type !== 'confirmation') continue;
    const key = cardKey(sessionId, row.workflowId, row.entry.id);
    if (waitsNow(row, runningWorkflow)) {
      waiting.set(key, { sessionId, workflowId: row.workflowId, at: 0, card: row.entry as SessionCard['card'] });
    } else ended.add(key);
  }
  const line: SessionCard[] = [];
  for (const item of served) {
    const key = keyOf(item);
    if (!drawn(item) || ended.has(key)) continue;
    const mine = waiting.get(key);
    line.push(mine ? { ...item, card: mine.card } : item);
    waiting.delete(key);
  }
  return [...line, ...waiting.values()];
}

export interface WaitingCardsState {
  /** 지금 기다리는 카드, 먼저 기다리기 시작한 것부터 — 한 번 보일 값이 아직 있는 답한 카드는 그 앞에 선다. */
  cards: SessionCard[];
  /** 기본 채팅에 섰다가 답한 다른 대화의 카드. */
  answered: SessionCard[];
  /** 답을 보내기 시작했다 — 응답이 올 때까지 카드는 제자리에 선다. 돌려받은 것을 응답이 온 뒤 부른다. */
  sending: (item: SessionCard) => () => void;
  /** 이 화면에서 답했다. `issued` 는 그 쓰기가 만든 한 번 보일 값 — 있으면 사람이 가져갈 때까지 카드가 남는다. */
  end: (item: SessionCard, issued?: IssuedValue[]) => void;
  issuedOf: (item: SessionCard) => IssuedValue[] | undefined;
  /** 한 번 보이는 값을 사람이 가져갔다. */
  taken: (item: SessionCard) => void;
  again: () => void;
}

interface Options {
  id: string;
  /** 기본 채팅이다 — 이 대화의 카드가 없어도 다른 대화의 카드를 읽는다. */
  isHome: boolean;
  rows: readonly Row[];
  runningWorkflow: string | null;
  /** 이 대화의 지난 사건을 다 받았다 — 그 전의 줄은 이미 답한 카드를 기다리는 모습으로 보일 수 있다. */
  caughtUp: boolean;
  /** 스트림에 붙어 있다 — 다시 붙으면 다시 읽는다. */
  connected: boolean;
}

/** 이 대화의 입력창 위에 설 카드들. 서버가 기록에서 그때그때 읽어 주므로 다른 곳에서 답한 카드는 다시 읽을 때 빠진다. */
export function useWaitingCards({ id, isHome, rows, runningWorkflow, caughtUp, connected }: Options): WaitingCardsState {
  const [served, setServed] = useState<{ id: string; items: SessionCard[] } | null>(null);
  const [answered, setAnswered] = useState<SessionCard[]>([]);
  const [closing, setClosing] = useState<ReadonlySet<string>>(new Set());
  const [inFlight, setInFlight] = useState<SessionCard[]>([]);
  const held = useIssuedCards(id);
  const [asked, setAsked] = useState(0);
  const [late, setLate] = useState(false);
  const again = useCallback(() => setAsked((n) => n + 1), []);

  const own = useMemo(() => lineUp([], rows, id, runningWorkflow).map(keyOf).join('\n'), [rows, id, runningWorkflow]);
  // 다른 사람의 에이전트가 물은 카드는 이 대화의 줄에 없다 — 물었다는 말이 있으면 서버에 묻는다.
  const askedHere = useMemo(() => rows.some((r) => r.entry.type === 'notice' && (r.entry as NoticeEntry).code === 'ask.asked'), [rows]);
  const on = isHome || own !== '' || askedHere;
  useSoonChanged(on, again);

  const reading = useRef({ id, sent: 0, shown: 0 });
  useEffect(() => {
    reading.current.id = id;
    return () => { reading.current.id = ''; };
  }, [id]);
  useEffect(() => { setServed(null); setAnswered([]); setClosing(new Set()); setInFlight([]); setLate(false); }, [id]);
  useEffect(() => {
    // 기본 채팅은 지난 말을 받는 동안 함께 읽는다 — 차례로 읽으면 선 대화를 카드가 뒤늦게 밀어 올린다.
    if (!on || !(connected || isHome)) return undefined;
    // 다시 묻는 사이에 온 답도 쓴다 — 버리면 카드가 그만큼 늦게 선다. 나중에 물은 답을 앞서 물은 것이 덮지는 않는다.
    const mine = ++reading.current.sent;
    listWaitingCards(id).then((items) => {
      if (reading.current.id !== id || mine < reading.current.shown) return;
      reading.current.shown = mine;
      setServed({ id, items: items.filter(drawn) });
    }, () => undefined);
    return undefined;
  }, [id, isHome, on, own, connected, asked]);
  useEffect(() => {
    if (!on) return undefined;
    const look = () => { if (document.visibilityState !== 'hidden') again(); };
    const poll = setInterval(look, POLL_MS);
    document.addEventListener('visibilitychange', look);
    return () => {
      clearInterval(poll);
      document.removeEventListener('visibilitychange', look);
    };
  }, [on, again]);
  useEffect(() => {
    const timer = setTimeout(() => setLate(true), FIRST_READ_MS);
    return () => clearTimeout(timer);
  }, [id]);

  // 다른 대화의 카드가 목록에서 빠지면 답했거나 만료한 것이다 — 답한 것은 기록으로 선다.
  const others = served === null ? null : served.items.filter((c) => c.sessionId !== id).map(keyOf).join('\n');
  useEffect(() => {
    if (!isHome || others === null) return undefined;
    let live = true;
    listAnsweredCards(id).then((items) => { if (live) setAnswered(items.filter(drawn)); }, () => undefined);
    return () => { live = false; };
  }, [id, isHome, others]);

  const timers = useRef(new Set<ReturnType<typeof setTimeout>>());
  useEffect(() => () => timers.current.forEach(clearTimeout), []);
  const sending = useCallback((item: SessionCard) => {
    setInFlight((was) => [...was, item]);
    return () => setInFlight((was) => was.filter((c) => c !== item));
  }, []);
  const end = useCallback((item: SessionCard, issued: IssuedValue[] = []) => {
    const key = keyOf(item);
    // 화면을 떠난 뒤에 온 응답의 값도 남는다 — 돌아오면 선다.
    if (issued.length > 0) issuedCards.hold(id, item, issued);
    const later = (run: () => void, ms: number) => {
      const timer = setTimeout(() => { timers.current.delete(timer); run(); }, ms);
      timers.current.add(timer);
    };
    const close = () => {
      setClosing((was) => new Set(was).add(key));
      later(() => {
        setClosing((was) => new Set([...was].filter((k) => k !== key)));
        again();
      }, CLOSING_MS);
    };
    if (item.sessionId === id && !item.asked) later(close, TOLD_MS);
    else close();
    again();
  }, [id, again]);
  const issuedOf = useCallback((item: SessionCard) => held.find((c) => keyOf(c.item) === keyOf(item))?.values, [held]);
  const taken = useCallback((item: SessionCard) => issuedCards.taken(id, item), [id]);

  const items = served?.id === id ? served.items : null;
  // 서버의 차례를 알기 전에 이 대화의 것만 세우면 먼저 기다린 다른 대화의 카드가 뒤늦게 앞에 끼어든다.
  const ready = (caughtUp && items !== null) || late;
  const cards = useMemo(() => {
    const kept = held.map((c) => c.item);
    if (!ready) return kept;
    const keys = new Set(kept.map(keyOf));
    const line = lineUp(items ?? [], rows, id, runningWorkflow).filter((c) => !closing.has(keyOf(c)) && !keys.has(keyOf(c)));
    line.forEach((c) => keys.add(keyOf(c)));
    // 서버는 승인됐다고 먼저 알리고, 쓰기가 끝난 뒤에야 그 값을 응답에 싣는다 — 그 사이에 걷으면 값이 설 자리가 없다.
    return [...kept, ...inFlight.filter((c) => !keys.has(keyOf(c)) && !closing.has(keyOf(c))), ...line];
  }, [ready, items, rows, id, runningWorkflow, closing, held, inFlight]);
  return { cards, answered, sending, end, issuedOf, taken, again };
}

/**
 * 화면이 바뀐 직후의 누름을 삼킨다. `what` 이 바뀌거나 상자의 아래 끝이 움직이면(단추는 그 끝에 맞춰 선다) 다시 센다.
 *
 * @returns 상자에 달 손잡이와, 아직 받지 않는 동안 true 인 값, 처음 선 뒤 한 번이라도 가라앉았는지(화면을 열 때마다 흐렸다 밝아지지 않게)
 */
function useSettling(box: { current: HTMLElement | null }, what: string) {
  const since = useRef(0);
  const pressedAt = useRef(0);
  const [settling, setSettling] = useState(false);
  const [arrived, setArrived] = useState(false);
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const start = useCallback(() => {
    since.current = performance.now();
    if (SETTLING.ms === 0) return;
    clearTimeout(timer.current);
    setSettling(true);
    timer.current = setTimeout(() => { setSettling(false); setArrived(true); }, SETTLING.ms);
  }, []);
  useLayoutEffect(start, [start, what]);
  useEffect(() => () => clearTimeout(timer.current), []);
  useEffect(() => {
    const el = box.current;
    if (!el || typeof ResizeObserver === 'undefined') return undefined;
    let bottom = el.getBoundingClientRect().bottom;
    const observer = new ResizeObserver(() => {
      const now = el.getBoundingClientRect().bottom;
      if (Math.abs(now - bottom) > MOVED_PX) start();
      bottom = now;
    });
    observer.observe(el);
    // 아래 끝을 미는 것은 상자 아래에 선 입력창이다.
    for (let next = el.nextElementSibling; next; next = next.nextElementSibling) observer.observe(next);
    return () => observer.disconnect();
  }, [box, start]);

  const swallow = (e: MouseEvent | KeyboardEvent, from: number) => {
    if (SETTLING.ms === 0 || from - since.current >= SETTLING.ms) return;
    e.preventDefault();
    e.stopPropagation();
  };
  return {
    settling,
    arrived,
    guard: {
      onPointerDownCapture: () => { pressedAt.current = performance.now(); },
      // 누르기 시작한 때로 따진다 — 앞 카드에서 누르기 시작해 늦게 뗀 손도 막는다. detail 0 은 키보드가 낸 누름이다.
      onClickCapture: (e: MouseEvent) => swallow(e, e.detail === 0 ? performance.now() : Math.min(pressedAt.current || Infinity, performance.now())),
      onKeyDownCapture: (e: KeyboardEvent) => { if (e.key === 'Enter' || e.key === ' ') swallow(e, performance.now()); },
    },
  };
}

export interface WaitingDockHandle {
  /** 접혀 있으면 편다 — 보던 카드 그대로. */
  open: () => void;
}

interface DockProps {
  ref?: Ref<WaitingDockHandle>;
  state: WaitingCardsState;
  sessionId: string;
  /** 카드마다 어느 일의 것인지 세운다 — 다른 대화의 카드도 서는 기본 채팅. */
  named: boolean;
  /** 폰에서 결과 패널을 보는 중이다 — 패널과 입력칸이 함께 보이도록 접힌 채 서고, 띠의 단추가 편다. */
  strip: boolean;
  /** [거절하고 고칠 점 쓰기] — 카드를 거절한 뒤 어떻게 고칠지를 이 대화의 입력칸에서 말하게 한다. */
  onAmend: (words: string) => void;
  /** 이 대화의 결과 파일 카드. */
  fileCard: (name: string, size?: number) => ReactNode;
  /** 다른 대화의 카드에 붙은 문서가 열릴 자리 — 이 대화의 Canvas. */
  canvas: CanvasState;
}

/**
 * 입력창 바로 위에 서는, 지금 사람을 기다리는 카드의 줄. 한 장만 보이고 나머지는 아래 띠로 옮겨 간다.
 *
 * <p>보이는 카드는 그것이 끝나거나 사람이 옮길 때만 바뀐다 — 먼저 기다린 카드가 뒤늦게 와도 자리를 빼앗지 않는다.
 */
export function WaitingDock(props: DockProps) {
  // 카드가 없는 동안은 접음·고른 카드가 남지 않는다.
  return props.state.cards.length === 0 ? null : <Dock {...props} />;
}

function Dock({ ref, state, sessionId, named, strip, onAmend, fileCard, canvas }: DockProps) {
  const { cards } = state;
  const box = useRef<HTMLElement>(null);
  useLayoutEffect(() => (box.current ? dockStands(box.current) : undefined), []);
  const [picked, setPicked] = useState<string | null>(null);
  const [folded, setFolded] = useState(strip);
  useEffect(() => setFolded(strip), [strip]);
  const at = Math.max(0, cards.findIndex((c) => keyOf(c) === picked));
  const current = cards[at];
  const key = keyOf(current);
  useEffect(() => setPicked(key), [key]);
  // 한 번 본 카드는 옮겨 가도 그대로 서 있다 — 쓰던 답이 남는다. 본 차례로 그려 이미 선 것이 자리를 옮기지 않게 한다.
  const seen = useRef<string[]>([]);
  if (!seen.current.includes(key)) seen.current.push(key);
  const mounted = seen.current.map((k) => cards.find((c) => keyOf(c) === k)).filter((c) => c !== undefined);
  const { settling, arrived, guard } = useSettling(box, `${key} ${folded}`);
  // 폰의 띠에서는 접힌 줄이 서 있지 않다 — 펴서 그린 뒤에야 포커스를 받는다.
  const focusSoon = () => requestAnimationFrame(() => box.current?.focus());
  useImperativeHandle(ref, () => ({
    open: () => { setFolded(false); focusSoon(); },
  }), []);

  // 열어야 보이는 카드에 지금 선 것 — 연 카드만 안다.
  const opened = useRef(new Map<string, AskOpened>());
  const onOpened = useCallback((of: SessionCard, now: AskOpened | null) => {
    if (now) opened.current.set(keyOf(of), now);
    else opened.current.delete(keyOf(of));
  }, []);
  const pageOf = (id: string) => box.current?.querySelector<HTMLIFrameElement>(`[data-testid=${JSON.stringify(`waiting-${id}`)}] [data-testid="confirm-preview"] iframe`) ?? null;
  const said = useRef<Parameters<typeof offerCards>[0]>(() => []);
  said.current = () => cards.filter((item) => item.card.state === 'waiting' || item.card.state === 'open').map((item) => ({
    kind: item.card.type, about: item.about?.trim() || askedOf(item.card), ...(item.card.no ? { no: item.card.no } : {}),
    drawn: !folded && keyOf(item) === key, says: cardSays(item, opened.current.get(keyOf(item))),
    ...(item.card.type === 'confirmation' && item.card.preview ? { page: () => pageOf(item.card.id) } : {}),
    show: () => { setFolded(false); setPicked(keyOf(item)); },
  }));
  useEffect(() => offerCards(() => said.current()), []);

  const go = (step: number) => {
    setFolded(false);
    setPicked(keyOf(cards[(at + step + cards.length) % cards.length]));
  };
  const count = t('waiting.count', { count: cards.length });
  return (
    <section ref={box} className="waiting" aria-label={t('waiting.label')} data-testid="waiting-cards" data-cards={cards.length} data-settling={settling} data-dim={settling && arrived} data-folded={folded}
      tabIndex={-1}>
      <div className="waiting__body" hidden={folded} {...guard}>
        {mounted.map((item) => (
          <CardView key={keyOf(item)} item={item} hidden={keyOf(item) !== key} own={item.sessionId === sessionId} named={named} state={state}
            onAmend={onAmend} fileCard={fileCard} canvas={canvas} onOpened={onOpened} />
        ))}
      </div>
      <div className="waiting__bar">
        <button type="button" className="waiting__fold" aria-expanded={!folded} data-testid="waiting-fold" data-looks="keeps" onClick={() => setFolded((f) => !f)}>
          <Icon name={folded ? 'chevronUp' : 'chevronDown'} />
          <b role="status">{count}</b>
          {folded && <CardNo card={current.card} />}
          {folded && <span className="waiting__peek">{nameOf(current, sessionId)}</span>}
          <span className="waiting__hint">{t(folded ? 'waiting.unfold' : 'waiting.fold')}</span>
        </button>
        {cards.length > 1 && (
          <>
            <Button variant="ghost" size="sm" square aria-label={t('waiting.previous')} data-tooltip={t('waiting.previous')}
              data-testid="waiting-previous" data-looks="keeps" onClick={() => go(-1)}><Icon name="chevronLeft" /></Button>
            <span className="waiting__at" data-testid="waiting-position">{t('waiting.position', { at: at + 1, count: cards.length })}</span>
            <Button variant="ghost" size="sm" square aria-label={t('waiting.next')} data-tooltip={t('waiting.next')}
              data-testid="waiting-next" data-looks="keeps" onClick={() => go(1)}><Icon name="chevronRight" /></Button>
          </>
        )}
      </div>
    </section>
  );
}

const aboutOf = (item: SessionCard) => item.about?.trim() || t('session.untitled');
const nameOf = (item: SessionCard, sessionId: string) => (item.sessionId === sessionId ? askedOf(item.card) : aboutOf(item));

/** 카드 한 장 — 카드는 그 대화의 것 그대로이고, 답도 그 대화로 간다. */
function CardView({ item, hidden, own, named, state, onAmend, fileCard, canvas, onOpened }: {
  item: SessionCard; hidden: boolean; own: boolean; onOpened: Opened;
} & Pick<DockProps, 'named' | 'state' | 'onAmend' | 'fileCard' | 'canvas'>) {
  const [error, setError] = useState('');
  // 질문 카드는 보내면 잠긴다 — 받아들여지지 않으면 새로 세워 다시 답하게 한다.
  const [tries, setTries] = useState(0);
  const [passing, setPassing] = useState(false);
  // 받아들여진 답이다 — 카드가 걷힐 때까지 다시 누르지 못한다.
  const [taken, setTaken] = useState(false);
  const { sessionId, card } = item;
  const about = aboutOf(item);

  const failed = (e: unknown) => {
    setError(describeFailure(e));
    // 이미 다른 곳에서 답했거나 만료했으면 다시 읽을 때 빠진다.
    state.again();
  };
  const onDecide: Decide = async (id, decision, secrets, content, text) => {
    setError('');
    const settled = state.sending(item);
    let issued: IssuedValue[];
    try {
      const sent = decide(sessionId, id, decision, secrets, content, text);
      if (decision === 'approve' && card.type === 'confirmation' && card.tool === START_VOICE) {
        pressedForVoice(id, sent.then(() => true, () => false));
        // The word to open comes in the conversation the card is of, which this page may not be showing.
        if (!own) followScreenLooks(sessionId);
      }
      issued = await sent;
    } catch (e) {
      settled();
      failed(e);
      return false;
    }
    state.end({ ...item, card: { ...(card as ConfirmationEntry), state: decision === 'approve' ? 'approved' : 'rejected', decidedAt: Date.now() } },
      issued);
    settled();
    if (issued.length === 0) setTaken(true);
    return issued;
  };
  const onPass = () => {
    setError('');
    setPassing(true);
    passQuestion(sessionId, card.id).then(() => state.end(item), (e: unknown) => { failed(e); setPassing(false); });
  };
  const onAnswer: AnswerFn = (id, answer, parts) => {
    setError('');
    answerQuestion(sessionId, id, answer, parts).then(
      () => { setTaken(true); state.end(item); },
      (e: unknown) => { failed(e); setTries((n) => n + 1); },
    );
  };

  return (
    <article className="waiting__card" hidden={hidden} inert={taken} data-testid={`waiting-${card.id}`}>
      {named ? <CardHead item={item} own={own} /> : <CardNo card={card} />}
      {item.asked && <AskedByLine asked={item.asked} />}
      {error && <Alert tone="error" compact>{error}</Alert>}
      {item.asked?.decides ? <DecisionCard item={item} onOpened={onOpened} onEnd={() => state.end(item)} onError={(e) => (e === null ? setError('') : failed(e))} /> : card.type === 'question'
        ? <QuestionView key={tries} question={card as QuestionEntry} onAnswer={onAnswer} />
        : <ConfirmationCard sessionId={sessionId} confirmation={card as ConfirmationEntry} onDecide={onDecide}
            onAmend={() => onAmend(own ? t('confirm.amend.prefill') : t('handed.amend', { name: about }))}
            issued={state.issuedOf(item)} onIssuedTaken={() => state.taken(item)}
            fileCard={own ? fileCard : (name, size) => (
              <SessionFile sessionId={sessionId} name={name} size={size} open={canvas.shown?.owner === sessionId && canvas.shown.answer === undefined && canvas.shown.name === name}
                onOpen={() => canvas.openFile(name, size, sessionId)} />
            )} />}
      {item.asked && (
        <Button variant="ghost" size="sm" className="waiting__pass" disabled={passing} data-testid="ask-pass" onClick={onPass}>{t('ask.pass')}</Button>
      )}
    </article>
  );
}

/** 열어야 보이는 카드에 지금 선 것을 알린다 — null 이면 아직 열지 않았다. */
type Opened = (item: SessionCard, now: AskOpened | null) => void;

/** 답이 곧 서버의 쓰기인 물음 — 사람이 열어야 서버를 부르고, 서버가 되물은 것을 쓰기 확인과 같은 카드로 세운다. */
function DecisionCard({ item, onOpened, onEnd, onError }: { item: SessionCard; onOpened: Opened; onEnd: () => void; onError: (e: unknown) => void }) {
  const { sessionId, card } = item;
  const [opened, setOpened] = useState<AskOpened | null>(null);
  const [opening, setOpening] = useState(false);
  const key = keyOf(item);
  const which = useRef(item);
  which.current = item;
  useEffect(() => {
    onOpened(which.current, opened);
    return () => onOpened(which.current, null);
  }, [onOpened, key, opened]);
  // 서버가 이어서 물으면 새 카드다 — 앞 카드에 채운 것이 남지 않는다.
  const [turn, setTurn] = useState(0);
  const box = useRef<HTMLDivElement>(null);
  // 연 단추를 두 번 누른 손이 그 자리에 선 [실행]을 누르지 않게 한다.
  const { guard } = useSettling(box, String(turn));

  const show = (next: AskOpened) => {
    if (next.ended) {
      if (next.message) showAlert(next.message, 'warning');
      onEnd();
      return;
    }
    setOpened(next);
    setTurn((n) => n + 1);
  };
  const open = () => {
    onError(null);
    setOpening(true);
    openAsk(sessionId, card.id).then(show, onError).finally(() => setOpening(false));
  };
  const press: Decide = async (id, decision, _secrets, content) => {
    onError(null);
    try {
      show(await decideAsk(sessionId, id, opened!, decision, content));
      return [];
    } catch (e) {
      // 연 지 오래됐거나 닿지 않았다 — 다시 열어 지금의 물음을 받는다.
      setOpened(null);
      onError(e);
      return false;
    }
  };

  if (opened?.card) {
    return (
      <div ref={box} {...guard}>
        <ConfirmationCard key={turn} sessionId={sessionId} confirmation={opened.card} onDecide={press} />
      </div>
    );
  }
  return (
    <div className="waiting__decision">
      <p>{linkify(card.type === 'question' ? card.prompt : '')}</p>
      {opened?.message && <Alert tone="warning" compact>{linkify(opened.message)}</Alert>}
      <Button variant="primary" size="sm" busy={opening} disabled={opening} data-testid="ask-open" onClick={open}>
        {t(opened ? 'ask.openAgain' : 'ask.open')}
      </Button>
    </div>
  );
}

/** 누구의 에이전트가 왜 물었고 앞서 누구에게 물었는가. */
function AskedByLine({ asked }: { asked: AskedBy }) {
  return (
    <div className="waiting__asked">
      <b>{t('ask.asked', { name: asked.by })}</b>
      <p>{linkify(asked.reason)}</p>
      {asked.before.length > 0 && <p>{t('ask.before', { names: asked.before.join(', ') })}</p>}
    </div>
  );
}

/** 어느 일의 카드인가 — 다른 대화의 것이면 그 대화로 가는 길이 함께 선다. */
function CardHead({ item, own }: { item: SessionCard; own: boolean }) {
  const about = own ? t('waiting.here') : aboutOf(item);
  return (
    <header className="waiting__head">
      <Icon name="listTodo" />
      <CardNo card={item.card} />
      <span className="waiting__about" title={about}>
        {!own && !item.asked && <span className="waiting__kind">{t(item.trigger ? 'handed.trigger' : 'handed.work')} </span>}{about}
      </span>
      {!own && (
        <a className="waiting__go" href={sessionPath(item.sessionId)} aria-label={t('handed.openNamed', { name: about })}>{t('handed.open')}</a>
      )}
    </header>
  );
}

/** 결정의 답 — 첫 줄은 승인했는지이고 그 아래가 카드에서 채운 칸이다. */
function decidedOf(answer: string): string {
  const [outcome, ...filled] = answer.split('\n');
  return [t(outcome === 'declined' ? 'confirm.done.rejected' : 'ask.decided'), ...filled].join(' · ');
}

/** 기본 채팅에 섰다가 답한 다른 대화의 카드 — 질문이면 그 대화에서와 같은 말풍선이고, 쓰기 확인과 결정이면 한 줄이며 펴면 그 카드다. */
export function AnsweredCard({ item }: { item: SessionCard }) {
  const { card, sessionId } = item;
  const [open, setOpen] = useState(false);
  if (card.type === 'question' && !item.asked?.decides) {
    const about = aboutOf(item);
    return (
      <div data-testid={`answered-${card.id}`}>
        <a className="said-by said-by--from" href={sessionPath(sessionId)} aria-label={t('handed.openNamed', { name: about })}>
          {item.asked ? t('ask.asked', { name: item.asked.by }) : `${t(item.trigger ? 'handed.trigger' : 'handed.work')} ${about}`}
        </a>
        <AnsweredQuestion question={card.answer ? card : { ...card, state: 'stale' }} at={card.answer ? item.at : undefined} />
      </div>
    );
  }
  // 답이 실리지 않은 질문은 답을 받지 못하고 끝난 것이다.
  const answer = card.type === 'question' ? card.answer && decidedOf(card.answer)
    : card.message ? messageOutcome(card)
    : confirmOutcome(card.state);
  return (
    <details className="card-answered" onToggle={(e) => setOpen(e.currentTarget.open)} data-testid={`answered-${card.id}`}>
      <summary>
        <Icon name="listTodo" />
        <CardNo card={card} />
        <span className="card-answered__about">{aboutOf(item)}</span>
        <span className="card-answered__what">{askedOf(card)}</span>
        <b className="card-answered__answer">{answer || t('waiting.closed')}</b>
      </summary>
      {open && <CardHead item={item} own={false} />}
      {open && (card.type === 'question' ? <QuestionView question={card} onAnswer={() => undefined} />
        : <ConfirmationCard sessionId={sessionId} confirmation={card} onDecide={async () => false} />)}
    </details>
  );
}

const ANSWERED = 'answeredCard';

/** 답한 카드의 줄을 대화의 때에 맞춰 끼운다 — 말과 말 사이에만 세워 잇달아 부른 도구의 묶음을 가르지 않는다. */
export function withAnswered(rows: Row[], answered: readonly SessionCard[]): Row[] {
  if (answered.length === 0) return rows;
  const said = (row: Row) => (row.entry.type === 'userMessage' || row.entry.type === 'agentMessage' ? (row.entry as AgentMessageEntry).at : undefined);
  const first = rows.map(said).find((at) => at !== undefined);
  const left = answered.filter((c) => first !== undefined && c.at >= first).sort((a, b) => a.at - b.at);
  const out: Row[] = [];
  const stand = (item: SessionCard) => out.push({ key: `answered ${keyOf(item)}`, workflowId: '', entry: { type: ANSWERED, item } });
  for (const row of rows) {
    const at = said(row);
    while (at !== undefined && left.length > 0 && left[0].at < at) stand(left.shift()!);
    out.push(row);
  }
  left.forEach(stand);
  return out;
}

/** {@link withAnswered} 가 끼운 줄의 카드. 아니면 undefined. */
export const answeredIn = (entry: Entry): SessionCard | undefined => (entry.type === ANSWERED ? (entry as { item?: SessionCard }).item : undefined);
