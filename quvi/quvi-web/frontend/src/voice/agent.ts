import {
  announceSessionsChanged, answerQuestion, interruptWorkflow, listSubSessions, listWaitingCards, readStream, sendMessage,
} from '../session/api';
import { sameWords } from '../session/chat/personTags';
import { bubblesOf } from '../session/data/answer-bubbles';
import { cardBook, piecesOf } from '../session/data/data-response';
import { applyEvent, emptySession } from '../session/reducer';
import type { AgentMessageEntry, CanvasLookEntry, ConfirmationEntry, Entry, QuestionEntry, SessionCard, UserMessageEntry } from '../session/types';
import { argument, editsSessions, placeWorks } from '../session/workPlace';
import { answerScreenLooks } from '../screen/looks';
import { retryAfter } from '../shell/updating';
import { OwnChat } from './ownChat';

// The person's own conversation with the agent, spoken to by this screen on their behalf: their default chat, or an ordinary one of its own
// while they have none. What the agent may do there, what it must ask and what is recorded are judged by the server as if the words had
// been typed.

export type Outcome =
  /** `handedOn`: other sessions work on it, and `onLater` brings what comes of that. */
  | { kind: 'done'; answer: string; handedOn?: boolean }
  | { kind: 'failed'; reason: string }
  | { kind: 'stopped' }
  /** Work of the page before that is not found any more. Its answer stands in the conversation. */
  | { kind: 'lost' };

/** What the agent waits for the person to do in the conversation. */
export interface Waiting { id: string; kind: 'confirmation' | 'question'; text: string }

/** Called once for each thing it waits for, and with null when it waits for none any more. */
export type OnWaiting = (waiting: Waiting | null) => void;

/** What came of work other sessions do. */
export interface Later {
  /** The default chat's words on it, empty when it had none, and null when they were given with another answer or there is nothing to tell. */
  answer: string | null;
  /** Every session has given a result. One that waits for something may bring another. */
  over: boolean;
}

export interface Asked {
  /** Never rejects. */
  outcome: Promise<Outcome>;
  /** The outcome is `stopped` from now on, whatever still comes, and nothing comes later. `isTurnStopped`: the server was told to stop the turn already. */
  stop: (isTurnStopped?: boolean) => void;
  /** Settles once the server has taken the words, or never will. */
  sending: Promise<void>;
  /** Where the page this one is loaded anew into finds it, without a turn while the server has not answered. Undefined while it was not sent. */
  at: () => Followed | undefined;
}

/** Words that were sent, and the turn they opened or joined. */
export interface Followed {
  session: string;
  text: string;
  turn?: string;
  joined: boolean;
  /** Turns of that conversation whose answers were told. */
  given: string[];
}

/** A request the voice hands on. */
export interface Spoken {
  /** The request, as people see it. */
  text: string;
  /** What only the agent is given with it. */
  spoken: string;
  /** Both without the names of the PC, once the voice was told some: the server takes these where the deployment hides them. */
  withoutPcNames?: { text: string; spoken: string };
}

export interface Agent {
  /** One at a time: ask again only when the last outcome is there. */
  ask: (request: Spoken, onWaiting: OnWaiting, onLater: (later: Later) => void) => Asked;
  /** As `ask`, for words a page before this one sent. */
  follow: (sent: Followed, onWaiting: OnWaiting, onLater: (later: Later) => void) => Asked;
  /** Work that still runs goes on, and its answer stands in the conversation. */
  close: () => void;
}

const RETRY_FIRST_MS = 1_000;
const RETRY_MAX_MS = 15_000;
/** A stopped turn that has not ended by then keeps its conversation; the next work gets a new one. */
const ENDS_MS = 10_000;
/** How often it is looked whether work in other sessions waits for the person. */
const CARDS_MS = 10_000;
/** So many turns back work of the page before is looked for, and for so long. */
const FOLLOW_TURNS = 20;
const FOUND_MS = 15_000;

/** The agent calls tools of the app on this screen; what this gives back is the answer. It never rejects, and begins no call once the work is dropped. */
type OnApp = (look: CanvasLookEntry, isStopped: () => boolean) => Promise<unknown>;

export interface AgentOptions {
  /** The person's default chat now, or null while they have none. */
  defaultChat: () => string | null;
  /** The conversation the words go to, each time it is another one. */
  onOpened: (sessionId: string) => void;
  onApp: OnApp;
  /** Where the words go while they have none. */
  own?: OwnChat;
}

export function openAgent({ defaultChat, onOpened, onApp, own = new OwnChat() }: AgentOptions): Agent {
  /** Its own conversation stands under `null`. */
  const lines = new Map<string | null, Promise<Line>>();
  let shown: string | null = null;
  let closed = false;
  /** The turn stopped last is ending; words sent before that would join it. */
  let ending: Promise<unknown> = Promise.resolve();

  function lineOf(chat: string | null, turns = 1): Promise<Line> {
    const there = lines.get(chat);
    if (there) return there;
    const opened = (async () => {
      const on = new Line(chat ?? await own.open(), onApp, turns);
      if (closed) on.close();
      return on;
    })();
    lines.set(chat, opened);
    opened.catch(() => { if (lines.get(chat) === opened) lines.delete(chat); });
    return opened;
  }

  async function run(request: Spoken | Followed, on: Listener, onStop: (end: (isTurnStopped: boolean) => void) => void, onSaid: (turn: Said) => void): Promise<Outcome> {
    await ending;
    if (on.isStopped()) return { kind: 'stopped' };
    const chat = defaultChat();
    const sent = 'session' in request ? request : null;
    if (sent && sent.session !== chat && sent.session !== own.now) return { kind: 'lost' };
    const was = lineOf(chat, sent ? FOLLOW_TURNS : 1);
    const line = await was;
    if (on.isStopped()) return { kind: 'stopped' };
    if (sent && line.id !== sent.session) return { kind: 'lost' };
    if (!closed && shown !== line.id) onOpened(shown = line.id);
    // The default chat is the person's and stays the one that is spoken to.
    const leave = () => {
      if (chat !== null) return;
      line.close();
      own.left(line.id);
      if (lines.get(chat) === was) lines.delete(chat);
    };
    const turn = 'session' in request ? line.goOn(request, on) : line.say(request, on);
    onSaid(turn);
    onStop((isTurnStopped) => {
      ending = Promise.race([
        turn.stop(isTurnStopped).then(() => true, () => false),
        new Promise<boolean>((resolve) => { setTimeout(() => resolve(false), ENDS_MS); }),
      ]).then((ended) => { if (!ended) leave(); });
    });
    // The first words name the conversation in the person's list.
    // A conversation that takes no words, because it was deleted or somebody else's turn runs there, is not tried again.
    void turn.sent.then(announceSessionsChanged, leave);
    return turn.outcome;
  }

  function ask(request: Spoken | Followed, onWaiting: OnWaiting, onLater: (later: Later) => void): Asked {
    let at: Asked['at'] = () => ('session' in request ? request : undefined);
    let isTaken!: () => void;
    const sending = new Promise<void>((resolve) => { isTaken = resolve; });
    let isStopped = false;
    let end: ((isTurnStopped: boolean) => void) | undefined;
    let stop!: Asked['stop'];
    const stopped = new Promise<void>((resolve) => {
      stop = (isTurnStopped = false) => {
        if (isStopped) return;
        isStopped = true;
        // At once: words that follow must find that this turn is ending.
        end?.(isTurnStopped);
        resolve();
      };
    });
    const on: Listener = {
      isStopped: () => isStopped,
      onWaiting: (waiting) => { if (!isStopped) onWaiting(waiting); },
      onLater,
    };
    const outcome = Promise.race([
      run(request, on, (how) => { end = how; }, (turn) => {
        at = turn.at;
        void turn.sent.then(isTaken, isTaken);
      })
        .catch((e: unknown): Outcome => ({ kind: 'failed', reason: e instanceof Error ? e.message : '' })),
      stopped.then((): Outcome => ({ kind: 'stopped' })),
    ]);
    void outcome.then(isTaken);
    return { outcome, stop, sending, at: () => at() };
  }

  return {
    ask,
    follow: ask,
    close() {
      closed = true;
      lines.forEach((line) => { void line.then((on) => on.close(), () => undefined); });
    },
  };
}

interface Listener {
  isStopped: () => boolean;
  onWaiting: OnWaiting;
  onLater: (later: Later) => void;
}

interface Said {
  sent: Promise<unknown>;
  outcome: Promise<Outcome>;
  /** Settled once the turn has ended, or at once when it is not this one's to stop. */
  stop: (isTurnStopped: boolean) => Promise<void>;
  at: () => Followed;
}

const isOver = (status: string) => status === 'completed' || status === 'interrupted' || status === 'failed';

/** One conversation, followed for as long as the voice is on. */
class Line {
  private state = emptySession;
  /** How the turns that ended did. */
  private readonly ended = new Map<string, { status?: string; message?: string }>();
  /** Turns whose answer is given to who asked, or was given: an answer that tells of several things is given once. */
  private readonly given = new Set<string>();
  private readonly abort = new AbortController();
  private readonly watchers = new Set<() => void>();
  /** Given all cards that wait, by one lookup for all the work that is followed. */
  private readonly cardWatchers = new Set<(items: SessionCard[]) => void>();
  private cards: ReturnType<typeof setInterval> | undefined;
  /** The work each session was given last. */
  private readonly lastGiven = new Map<string, Listener>();

  /** @param turns so many of the last ones are read when it opens */
  constructor(readonly id: string, private readonly onApp: OnApp, private readonly turns: number) {
    void this.follow();
  }

  close(): void {
    this.abort.abort();
    this.watchers.clear();
    this.cardWatchers.clear();
    clearInterval(this.cards);
  }

  say({ text, ...more }: Spoken, on: Listener): Said {
    const before = new Set(this.state.entries.map(({ key }) => key));
    return this.heed(text, before, sendMessage(this.id, text, [], { appScreen: true, ...more }), on);
  }

  goOn({ text, turn, joined, given }: Followed, on: Listener): Said {
    given.forEach((one) => this.given.add(one));
    return this.heed(text, new Set(), Promise.resolve({ workflowId: turn, mode: joined ? 'joined' : 'started' }), on, true);
  }

  /** @param before the rows that stood there when the words were sent. @param isOld they were sent by a page before this one */
  private heed(text: string, before: Set<string>, sending: Promise<{ workflowId?: string; mode: string; text?: string }>, on: Listener, isOld = false): Said {
    const answered = new Set<string>();
    const tellWaiting = waitingTeller(on.onWaiting);
    let named: string | undefined;
    let joined = false;
    let isSent = false;
    const sent = sending.then((said) => {
      named = said.workflowId || undefined;
      text = said.text ?? text;
      joined = said.mode === 'joined';
      isSent = true;
    });
    const words = () => this.state.entries.filter(({ key, entry }) => entry.type === 'userMessage' && !before.has(key)
      && sameWords(text, (entry as UserMessageEntry).text)).at(-1);
    // Words that joined a turn which ended without taking them are the next turn's. A turn that was over before the server answered is not
    // named by it.
    const turnNow = () => {
      if (named !== undefined && !joined) return named;
      const row = words();
      if (row) return row.workflowId;
      return this.isWaiting(text) ? undefined : named;
    };
    const over = sent.then(() => new Promise<string | null>((resolve) => {
      const isThere = () => {
        const turn = turnNow();
        return turn !== undefined && (this.ended.has(turn) || this.state.entries.some(({ workflowId }) => workflowId === turn));
      };
      if (isOld) {
        setTimeout(() => {
          if (isThere() || this.isWaiting(text)) return;
          this.watchers.delete(look);
          resolve(null);
        }, FOUND_MS);
      }
      const look = () => {
        const turn = turnNow();
        if (turn === undefined) return;
        if (!on.isStopped()) this.given.add(turn);
        if (this.ended.has(turn)) {
          this.watchers.delete(look);
          tellWaiting([]);
          resolve(turn);
          return;
        }
        // The turns the person typed are answered by the page that shows them.
        if (this.state.workflowId === turn) answerScreenLooks(this.id, this.state);
        for (const { workflowId, entry } of this.state.entries) {
          const asks = entry as CanvasLookEntry;
          if (workflowId !== turn || asks.type !== 'canvasLook' || asks.mode !== 'app' || asks.state !== 'open' || answered.has(asks.id)) continue;
          answered.add(asks.id);
          // What was dropped moves the screen no more.
          if (!on.isStopped()) void this.onApp(asks, on.isStopped).then((result) => answerQuestion(this.id, asks.id, JSON.stringify(result))).catch(() => undefined);
        }
        tellWaiting(this.state.entries.flatMap((row) => (row.workflowId === turn ? waitingOf(row.entry) : [])));
      };
      this.watchers.add(look);
      look();
    }));
    const handed = over.then((turn) => (turn === null ? { opened: [], spokenTo: [] } : this.handedOn(turn, words()?.key)));
    // Words that joined may have opened a turn of their own since: theirs is one they stand at the head of, and alone. Others that waited with
    // them come right after.
    const isOwn = (turn: string | undefined) => {
      const said = this.state.entries.filter(({ workflowId, entry }) => workflowId === turn && entry.type === 'userMessage');
      if (said.length > 1) return false;
      return !joined || (said.length === 1 && !(said[0].entry as UserMessageEntry).joined && !this.state.handing?.length);
    };
    const taken = () => new Promise<void>((resolve) => {
      const look = () => {
        if (!words()) return;
        this.watchers.delete(look);
        resolve();
      };
      this.watchers.add(look);
    });
    const end = async (isTurnStopped: boolean) => {
      const turn = turnNow();
      if (turn === undefined || !this.ended.has(turn)) {
        // Somebody else's words are answered by that turn too.
        if (!isOwn(turn)) return;
        // One the server did not name is over already.
        // Told a second time, the server could stop the turn that comes after.
        if (turn !== undefined && !isTurnStopped) await interruptWorkflow(this.id);
        await over;
      }
      // A session that was there before may have other work.
      const { opened } = await handed;
      await Promise.allSettled(opened.map((id) => interruptWorkflow(id)));
    };
    return {
      sent,
      outcome: Promise.all([over, handed]).then(([turn, to]) => {
        if (on.isStopped()) return { kind: 'stopped' };
        // The server never answered the page before, so it may not have come there at all.
        if (turn === null) return named === undefined ? { kind: 'failed', reason: 'It is not known whether the request reached the agent.' } : { kind: 'lost' };
        const outcome = this.outcomeOf(turn);
        const all = [...to.opened, ...to.spokenTo];
        if (outcome.kind !== 'done' || all.length === 0) return outcome;
        // Begins once this answer was taken: a result may stand there already.
        setTimeout(() => this.followWork(all, turn, on, tellWaiting), 0);
        return { ...outcome, handedOn: true };
      }),
      stop: async (isTurnStopped) => {
        await sent;
        const turn = turnNow();
        if (turn !== undefined) this.given.delete(turn);
        // Not waited for: somebody else's turn runs until these words are taken, and must not hold up the next ones. A stop on the screen was
        // of that turn, not of the one that takes them.
        if (joined && !words()) void taken().then(() => end(false)).catch(() => undefined);
        else await end(isTurnStopped);
      },
      at: () => ({ session: this.id, text, turn: isSent ? turnNow() : undefined, joined, given: [...this.given] }),
    };
  }

  private isWaiting(text: string): boolean {
    return [...this.state.waiting, ...this.state.handing ?? []].some((waiting) => sameWords(waiting, text));
  }

  /** The sessions the turn gave work to after the words were said. */
  private async handedOn(turn: string, words: string | undefined): Promise<{ opened: string[]; spokenTo: string[] }> {
    const { entries } = this.state;
    const rows = entries.slice(words === undefined ? 0 : entries.findIndex(({ key }) => key === words)).filter((row) => row.workflowId === turn);
    const calls = rows.flatMap((row) => editsSessions(row) ?? []);
    if (calls.length === 0) return { opened: [], spokenTo: [] };
    const works = await listSubSessions(this.id).catch(() => []);
    const all = entries.filter((row) => row.workflowId === turn);
    const placed = placeWorks(works.filter((work) => work.openedByWorkflowId === turn), all);
    return {
      opened: rows.flatMap(({ key }) => (placed.get(key) ?? []).map((work) => work.id)),
      spokenTo: calls.flatMap((call) => (argument(call, 'operation') === 'say' ? argument(call, 'sessionId') ?? [] : [])),
    };
  }

  /** The default chat tells of the work in turns of its own, or in one the person opened. */
  private followWork(sessions: string[], after: string, on: Listener, tellWaiting: (now: Waiting[]) => void): void {
    if (this.abort.signal.aborted) return;
    const working = new Set(sessions);
    const seen = new Set([after]);
    sessions.forEach((id) => this.lastGiven.set(id, on));
    const stop = () => {
      this.watchers.delete(look);
      this.cardWatchers.delete(lookAtCards);
    };
    const look = () => {
      if (on.isStopped()) {
        stop();
        return;
      }
      const from = this.state.entries.map(({ workflowId }) => workflowId).lastIndexOf(after) + 1;
      for (const { workflowId, entry } of this.state.entries.slice(from)) {
        const news = entry.type === 'userMessage' ? ((entry as UserMessageEntry).reports ?? []).filter((r) => sessions.includes(r.sessionId)) : [];
        const end = this.ended.get(workflowId);
        if (news.length === 0 || end === undefined || seen.has(workflowId)) continue;
        seen.add(workflowId);
        const ends = news.filter((r) => isOver(r.status) && working.delete(r.sessionId)).length > 0;
        const answer = end.status === undefined || end.status === 'completed' ? this.answerOf(workflowId) : '';
        const tells = !this.given.has(workflowId) && (answer !== '' || ends);
        this.given.add(workflowId);
        on.onLater({ answer: tells ? answer : null, over: working.size === 0 });
      }
    };
    // A session that gave its result may go on and wait for the person then. Given other work since, it waits for that one.
    const isOurs = (id: string) => working.has(id) || (sessions.includes(id) && this.lastGiven.get(id) === on);
    const lookAtCards = (items: SessionCard[]) => {
      if (on.isStopped()) {
        stop();
        return;
      }
      // A question the default chat may answer comes to it, and it says what it needs.
      tellWaiting(items.flatMap(({ sessionId, card }) => (isOurs(sessionId) && card.type === 'confirmation' ? waitingOf(card) : [])));
    };
    this.cardWatchers.add(lookAtCards);
    this.cards ??= setInterval(() => {
      if (this.cardWatchers.size === 0) return;
      listWaitingCards(this.id).then((items) => [...this.cardWatchers].forEach((tell) => tell(items)), () => undefined);
    }, CARDS_MS);
    this.watchers.add(look);
    look();
  }

  private async follow(): Promise<void> {
    const { signal } = this.abort;
    let retry = RETRY_FIRST_MS;
    while (!signal.aborted) {
      try {
        // Of a long conversation only the last turn comes: what is asked here comes after it.
        await readStream(this.id, this.state.lastSeq, (event) => {
          retry = RETRY_FIRST_MS;
          this.state = applyEvent(this.state, event, Date.now());
          const { workflowId } = event;
          if (workflowId && event.type === 'workflow.completed') this.ended.set(workflowId, { status: event.status, message: event.error?.message });
          [...this.watchers].forEach((look) => look());
        }, signal, undefined, this.turns);
      } catch {
        // Opened again below, from the last event that came.
      }
      if (signal.aborted) return;
      await retryAfter(retry, signal);
      retry = Math.min(retry * 2, RETRY_MAX_MS);
    }
  }

  private outcomeOf(turn: string): Outcome {
    const end = this.ended.get(turn);
    if (end?.status !== undefined && end.status !== 'completed') return { kind: 'failed', reason: end.message ?? end.status };
    const answer = this.answerOf(turn);
    return answer ? { kind: 'done', answer } : { kind: 'failed', reason: 'it ended without an answer' };
  }

  // As the conversation shows it: the figures the server filled in stand where the answer points at them.
  private answerOf(turn: string): string {
    const { entries } = this.state;
    const row = entries.filter(({ workflowId, entry }) => workflowId === turn && entry.type === 'agentMessage'
      && (entry as AgentMessageEntry).phase !== 'commentary').at(-1);
    const book = cardBook(entries, null);
    const text = row ? (row.entry as AgentMessageEntry).text : '';
    const said = bubblesOf(text).join('\n\n');
    return piecesOf(said, said, row ? book.own.get(row.key) ?? [] : [], book.byId, false)
      .map((p) => (p.kind === 'text' ? p.text : p.card.text)).join('\n').trim();
  }
}

function waitingOf(entry: Entry): Waiting[] {
  if (entry.type === 'confirmation' && (entry as ConfirmationEntry).state === 'waiting') {
    const { id, tool, summary } = entry as ConfirmationEntry;
    return [{ id, kind: 'confirmation', text: summary?.join('\n') || tool }];
  }
  if (entry.type === 'question' && (entry as QuestionEntry).state === 'open') {
    const { id, prompt } = entry as QuestionEntry;
    return [{ id, kind: 'question', text: prompt }];
  }
  return [];
}

/** Given all that waits now, tells of each once, and once that nothing waits any more. */
function waitingTeller(onWaiting: OnWaiting): (now: Waiting[]) => void {
  const told = new Set<string>();
  let waited = false;
  return (now) => {
    if (now.length === 0 && waited) onWaiting(null);
    waited = now.length > 0;
    for (const waiting of now) {
      if (told.has(waiting.id)) continue;
      told.add(waiting.id);
      onWaiting(waiting);
    }
  };
}
