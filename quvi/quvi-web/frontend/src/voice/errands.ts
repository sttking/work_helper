import type { Agent, Asked, Followed, Later, Outcome, Spoken, Waiting } from './agent';
import { answeringNow, type Answering } from '../screen/answering';
import { inTheirLanguage } from './language';
import type { VoiceTool } from './model';
import type { Done, Idle, Utterance } from './talk';
import type { WaitingWords } from './waiting';
import { settled } from './writing';

// What the voice cannot find out itself is handed to the agent, and told when it comes back. The voice goes on meanwhile: a question or
// noise in between neither ends the work nor loses its result; being asked to drop it does both.

const ASK = 'ask_agent';
const STOP = 'stop_agent';
/** After an answer, this long for the next question before a result is told. */
const AFTER_ANSWER_MS = 2_000;
const MAX_REQUEST = 4_000;
const MAX_ANSWER = 8_000;
/** So much of what was said goes with a request, in the person's own words, the newest part. */
const MAX_SAID_CHARS = 6_000;

/** So many of the last things said go with a meeting that is written down. */
const MAX_SAID = 4;

/** The last things said that the agent has not been given yet; from now on it has. Those before them are left for the next request. */
export function takeSaid(heard: Utterance[], most = MAX_SAID): Utterance[] {
  // What was dictated into a field stands there, and is no request.
  const said = heard.filter((u) => !u.written && !u.handedOn).slice(-most);
  said.forEach((u) => { u.handedOn = true; });
  return said;
}

export const textsOf = (said: Utterance[]): string[] => said.map((u) => u.text.trim()).filter(Boolean);

export interface ErrandsOptions {
  agent: Agent;
  /** What the agent is given: the request, and with it what the person said themselves (`cut`: not all of it), what they asked for beside it that follows by itself (`next`), and what the screen shows. */
  brief: (request: string, said: Utterance[], more: { cut: boolean; next: string[] }) => Promise<Spoken>;
  tell: (text: string) => void;
  /** Nobody speaks and nothing is being done. */
  idle: () => boolean;
  /** Read each time: the person may choose otherwise while work is under way, and then calls {@link Errands.waitsAnew}. */
  waiting: () => WaitingWords;
  /** From here on this request is the agent's, whatever becomes of the voice. */
  onHandedOn?: (request: string) => void;
  /** How many pieces of work are under way, and whether one waits for the person. */
  onState: (state: ErrandsState) => void;
}

export interface ErrandsState { open: number; waits: boolean }
export const NO_ERRANDS: ErrandsState = { open: 0, waits: false };

interface Errand { request: string; said: Utterance[]; at: number; asked?: Asked; waits: boolean; over?: boolean;
  /** Sent by the page before this one. */ sent?: Followed;
  /** Its first answer was told. */ told?: boolean;
  /** Since when nothing was said of it, once somebody works on it. */ quietSince?: number;
  /** That it takes longer was said, or its moment passed. */ still?: boolean }
interface News { errand: Errand; text: string; waiting?: boolean; brokenInto?: boolean; again?: boolean }

/** What the page this one is loaded anew into goes on with. */
export interface Unfinished {
  errands: { request: string; said: Utterance[]; sent?: Followed; told: boolean }[];
  /** What was not told yet, as a model is given it: results, and what it was to hand on when the person spoke on. */
  news: string[];
}

const STOPPED: Done = { result: { stopped: true, next: 'Say in a few words that you stopped the answer on the screen.' }, mustSpeak: true };

/** @param onStopped once the server took it */
async function stopAnswer(answer: Answering | null, onStopped: () => void): Promise<Done> {
  if (!answer) return { outcome: 'none', result: { stopped: false, next: 'No answer runs in the conversation on the screen now, or it is being stopped already. Say so.' }, mustSpeak: true };
  if (!await answer.stop()) {
    return { outcome: 'failed', result: { stopped: false, next: 'The server did not take it. Say so, and that they can press the stop button or have it tried again.' }, mustSpeak: true };
  }
  onStopped();
  return STOPPED;
}

export const isErrand = (name: string) => name === ASK || name === STOP;

export class Errands {
  /** The first is with the agent, the others wait for it to end. */
  private errands: Errand[] = [];
  /** What the agent gave to other sessions, in that order. One that is over may bring more, for a session can wait for something. */
  private away: Errand[] = [];
  private running = false;
  private handedOn = 0;
  private news: News[] = [];
  private telling: News | null = null;
  /** What the model wanted to hand on when the person spoke on, and has not handed on since. */
  private givenUp: string[] = [];
  /** Handed on since the first of these. */
  private since: string[] = [];
  private timer: ReturnType<typeof setTimeout> | undefined;
  private stillTimer: ReturnType<typeof setTimeout> | undefined;
  private over = false;

  constructor(private readonly options: ErrandsOptions) {}

  readonly tools: VoiceTool[] = [
    {
      name: ASK,
      description: 'Hands a question or a task to the agent, which can do whatever the person could ask for in a chat: show and change every setting, such as which model the agent uses, change this app itself, '
        + 'find things on the web, in issues, documents and data, make files, write to people. Use it for everything the app\'s own tools '
        + 'cannot answer or do, also when you do not know what the words refer to: the agent can look for it. What one of the app\'s tools '
        + 'can do, do with that tool. It takes a while: the result comes to you by itself later, and you can talk meanwhile. Never guess the result. Call it as soon as something is asked for.',
      parameters: {
        type: 'object',
        properties: {
          requests: { type: 'array', items: { type: 'string' }, description: 'Each thing that was asked for by itself: three different things asked in one breath are three texts, one thing with all its details is one. Each is what the person asks of the agent, in their language and as they would say it, such as "Sum up the minutes of yesterday", and not what you promise them: "I" is the person and "you" the agent, never "the user". It is whole, with what was said before only as far as it cannot be understood without. Write out every address, number and name whole, as a tool gave it to you, never "that address". What you do not know '
            + 'yourself, leave in their own words' },
          instead: { type: 'boolean', description: 'true when the person changed their mind: what was handed on last is dropped for this' },
        },
        required: ['requests'],
      },
    },
    {
      name: STOP,
      description: 'Stops one of three things. Call it when somebody tells you to stop, to leave it or that it is no longer needed, also while you are telling a result. A mere interruption or another question is no reason.',
      parameters: { type: 'object', properties: { what: { type: 'string', enum: ['my_voice', 'handed_on', 'screen_answer'], description: 'my_voice: you are told to be quiet, to hush, to wait or just to stop. The answer on the screen is only written and makes no '
        + 'sound, so quiet is always about you. handed_on: everything you handed to the agent, and any result not told yet. screen_answer: the answer being written in the conversation on the screen, only when they speak of that answer or of the question they typed' } }, required: ['what'] },
    },
  ];

  run(name: string, args: Record<string, unknown>, heard: Utterance[] = []): Done | Promise<Done> {
    if (name === STOP) {
      const answer = answeringNow();
      if (args.what === 'screen_answer') {
        const own = answer ? [...this.errands, ...this.away].filter((e) => e.asked?.at()?.turn === answer.turn) : [];
        // Work of its own that is answered there is dropped, or its end would be told as news.
        return stopAnswer(answer, () => this.dropAll(own, true));
      }
      if (args.what === 'my_voice') {
        // What was being told is not begun again.
        this.telling = null;
        const underWay = this.errands.length + this.working().length;
        return { result: { quiet: true, underWay, next: 'Say "okay" in their language and nothing else, then be silent. Nothing else was stopped.' }, mustSpeak: true };
      }
      const dropped = this.drop();
      return { result: { dropped, next: 'Say so in a few words, then be silent.' }, mustSpeak: true };
    }
    const requests = requestsOf(args);
    if (requests.length === 0) return { result: { error: 'requests is required' }, mustSpeak: true };
    if (args.instead === true) this.dropLast();
    const anew = requests.filter((request) => ![...this.errands, ...this.working()].some((e) => e.request === request));
    if (anew.length === 0) {
      return { result: { underWay: true, next: 'It was handed on already. Say that you are still waiting for it.' }, mustSpeak: true };
    }
    const said = takeSaid(heard, Infinity);
    this.givenUp = this.givenUp.filter((r) => !requests.includes(r));
    if (this.givenUp.length > 0) this.since.push(...anew);
    // The words are the same for all of them, and go with the first.
    anew.forEach((request, n) => this.errands.push({ request, said: n === 0 ? said : [], at: ++this.handedOn, waits: false }));
    anew.forEach((request) => this.options.onHandedOn?.(request));
    this.changed();
    void this.work();
    if (!this.options.waiting().takingOn) {
      return { result: { handedOn: true, next: 'Say nothing of it: the person wants no words of waiting. The result comes by itself.' }, when: 'silent' };
    }
    return { result: { handedOn: true, next: 'Say in a few words that you are looking into it. Do not guess the result: it comes by itself.' }, mustSpeak: true };
  }

  get unfinished(): Unfinished | null {
    const errands = [...this.away, ...this.errands].map(({ request, said, asked, sent, told }) => ({
      request, said, sent: asked?.at() ?? sent, told: told === true,
    }));
    const { telling } = this;
    // One broken into twice was heard enough of.
    const cut = telling && !(telling.brokenInto && telling.again) ? [telling] : [];
    const news = [...(this.givenUp.length > 0 ? [givenUpText(this.givenUp, this.since)] : []), ...[...cut, ...this.news].filter((n) => !n.waiting).map(wordsOf)];
    return errands.length + news.length > 0 ? { errands, news } : null;
  }

  /** What was handed on last is with the server, or will not be. */
  get sending(): Promise<void> {
    return this.errands[0]?.asked?.sending ?? Promise.resolve();
  }

  /** For the page that comes. This one goes on running for a moment, and sends and tells nothing more: the next one does. */
  handOver(): Unfinished | null {
    const { unfinished } = this;
    this.over = true;
    clearTimeout(this.timer);
    clearTimeout(this.stillTimer);
    for (const { asked } of this.errands) if (asked && !asked.at()) asked.stop();
    return unfinished;
  }

  /** Before anything else is handed on. */
  goOn({ errands, news }: Unfinished): void {
    this.errands = errands.map(({ request, said, sent, told }) => ({
      request, said, at: ++this.handedOn, waits: false, sent, told,
    }));
    this.changed();
    for (const text of news) this.bring({ errand: { request: '', said: [], at: ++this.handedOn, waits: false }, text });
    void this.work();
  }

  get isTelling(): boolean {
    return this.telling !== null;
  }

  /** Whatever was being said or done is over. True when it speaks next, so that nothing else should. */
  idle(after: Idle): boolean {
    clearTimeout(this.timer);
    this.endTelling();
    if (after === 'nothing') return false;
    if (this.givenUp.length > 0) {
      this.options.tell(givenUpText(this.givenUp, this.since));
      [this.givenUp, this.since] = [[], []];
      return true;
    }
    if (this.news.length === 0) return false;
    if (after === 'answered') this.timer = setTimeout(() => this.tell(), AFTER_ANSWER_MS);
    else this.tell();
    return true;
  }

  /** Nothing is being said any more. */
  endTelling(): void {
    const { telling } = this;
    this.telling = null;
    // Told once more, and not for ever: whoever goes on talking has heard enough of it.
    if (telling?.brokenInto && !telling.again) this.news.unshift({ ...telling, brokenInto: false, again: true });
  }

  /** The person spoke on before this was handed on: the model may take it up with their next words, and is reminded of it when it does not. */
  notBegun(name: string, args: Record<string, unknown>): void {
    if (name !== ASK) return;
    for (const request of requestsOf(args)) if (!this.givenUp.includes(request)) this.givenUp.push(request);
  }

  /** Somebody broke in, and is answered first. */
  spokenTo(): void {
    if (this.telling) this.telling.brokenInto = true;
  }

  /** Another model speaks from here on: it tells all of the result that was being told. */
  anew(): void {
    const { telling } = this;
    this.telling = null;
    // One broken into twice was heard enough of, whoever speaks.
    if (telling && !(telling.brokenInto && telling.again)) this.news.unshift({ errand: telling.errand, text: telling.text });
  }

  /** The person chose other words of waiting: what is under way counts from now. */
  waitsAnew(): void {
    for (const errand of [...this.errands, ...this.away]) if (errand.quietSince !== undefined) errand.quietSince = performance.now();
    this.waitOn();
  }

  end(): void {
    // What was handed over, or sent by the page before, is not sent once more.
    const left = this.over ? [] : this.errands.filter((e) => !e.asked && !e.sent);
    this.over = true;
    clearTimeout(this.timer);
    clearTimeout(this.stillTimer);
    this.errands = [];
    this.away = [];
    this.news = [];
    this.telling = null;
    [this.givenUp, this.since] = [[], []];
    this.options.agent.close();
    // Asked for and not given to the agent yet: it is given now, and answered in the conversation.
    void Promise.all(left.map((e) => this.briefOf(e, left.slice(left.indexOf(e) + 1)))).then((requests) => {
      requests.forEach((request) => this.options.agent.ask(request, () => undefined, () => undefined));
    }, () => undefined);
    this.options.onState(NO_ERRANDS);
  }

  private working(): Errand[] {
    return this.away.filter((e) => !e.over);
  }

  /** A changed mind is about what was handed on last, of all that is open or not told to its end. */
  private dropLast(): void {
    const untold = [...this.news, ...(this.telling ? [this.telling] : [])].map((n) => n.errand);
    const [last] = [...this.errands, ...this.working(), ...untold].sort((a, b) => b.at - a.at);
    if (last) this.dropAll([last]);
  }

  private drop(): number {
    const dropped = this.errands.length + this.working().length;
    this.dropAll([...this.errands, ...this.away]);
    this.news = [];
    this.telling = null;
    [this.givenUp, this.since] = [[], []];
    return dropped;
  }

  private dropAll(dropped: Errand[], isTurnStopped = false): void {
    const stays = (e: Errand) => !dropped.includes(e);
    this.errands = this.errands.filter(stays);
    this.away = this.away.filter(stays);
    this.news = this.news.filter((n) => stays(n.errand));
    if (this.telling && !stays(this.telling.errand)) this.telling = null;
    dropped.forEach((e) => e.asked?.stop(isTurnStopped));
    this.changed();
  }

  // The agent is asked one thing after the other: words said to it while it works would join that work, and one answer would stand for both.
  private async work(): Promise<void> {
    if (this.running) return;
    this.running = true;
    for (let errand = this.errands[0]; errand && !this.over; errand = this.errands[0]) {
      const outcome = await this.askFor(errand);
      // Dropped meanwhile: what came of it is nobody's any more.
      if (this.errands[0] !== errand) continue;
      this.errands.shift();
      // What it waited for is settled.
      this.news = this.news.filter((n) => n.errand !== errand);
      errand.waits = false;
      const isTold = errand.told === true;
      if (outcome.kind === 'done' && outcome.handedOn) {
        this.away.push(errand);
        // That it was given on is said now.
        [errand.quietSince, errand.still] = [performance.now(), true];
        errand.told = true;
      }
      this.changed();
      if (outcome.kind === 'lost' || isTold) continue;
      this.bring({ errand, text: textOf(errand.request, outcome) });
    }
    this.running = false;
  }

  private briefOf({ request, said }: Errand, next: Errand[]): Promise<Spoken> {
    const heard = said.filter((u) => u.text.trim());
    let from = heard.length;
    for (let left = MAX_SAID_CHARS; from > 0; from--) {
      left -= heard[from - 1].text.length;
      if (left < 0 && from < heard.length) break;
    }
    return this.options.brief(request, heard.slice(from), { cut: from > 0, next: next.map((e) => e.request) });
  }

  private async askFor(errand: Errand): Promise<Outcome> {
    errand.quietSince = performance.now();
    this.waitOn();
    const { sent } = errand;
    if (!sent && errand.said.length > 0) await settled(errand.said);
    const request = sent ?? await this.briefOf(errand, this.errands.slice(1));
    if (this.over || this.errands[0] !== errand) return { kind: 'stopped' };
    const { agent } = this.options;
    const onWaiting = (waiting: Waiting | null) => {
      errand.waits = waiting !== null;
      this.changed();
      if (waiting) this.bring({ errand, text: waitingText(errand.request, waiting), waiting: true });
      else this.news = this.news.filter((n) => n.errand !== errand || !n.waiting);
    };
    const onLater = (later: Later) => this.later(errand, later);
    errand.asked = 'session' in request ? agent.follow(request, onWaiting, onLater) : agent.ask(request, onWaiting, onLater);
    return errand.asked.outcome;
  }

  /** When the voice next says of this work that it goes on; null when it does not. */
  private stillAt({ quietSince, still }: Errand): number | null {
    const { stillAfterMs, stillEveryMs } = this.options.waiting();
    if (quietSince === undefined || stillAfterMs === null) return null;
    const after = still ? stillEveryMs : stillAfterMs;
    return after === null ? null : quietSince + after;
  }

  private waitOn(): void {
    clearTimeout(this.stillTimer);
    if (this.over) return;
    const times = [...this.errands, ...this.working()].map((e) => this.stillAt(e)).filter((at) => at !== null);
    if (times.length > 0) this.stillTimer = setTimeout(() => this.sayStill(), Math.max(0, Math.min(...times) - performance.now()));
  }

  // While somebody speaks its moment passes: they hear that nothing is stuck, and the next one comes.
  private sayStill(): void {
    const now = performance.now();
    const due = [...this.errands, ...this.working()].filter((e) => (this.stillAt(e) ?? Infinity) <= now);
    for (const errand of due) [errand.quietSince, errand.still] = [now, true];
    // What waits for the person was told, and is no matter of waiting longer.
    const goOn = due.filter((e) => !e.waits);
    if (goOn.length > 0 && this.options.idle()) {
      this.options.tell(`The agent still works on ${goOn.map((e) => `"${e.request}"`).join(' and ')}. Say in a few words that it takes a little longer, and nothing of the result.`);
    }
    this.waitOn();
  }

  private later(errand: Errand, { answer, over }: Later): void {
    if (!this.away.includes(errand)) return;
    if (over) [errand.over, errand.waits] = [true, false];
    this.changed();
    if (answer !== null) this.bring({ errand, text: laterText(errand.request, answer) });
  }

  private bring(news: News): void {
    if (this.over) return;
    this.news.push(news);
    this.tell();
  }

  private tell(): void {
    if (this.over || this.telling || !this.options.idle()) return;
    clearTimeout(this.timer);
    const next = this.news.shift();
    if (!next) return;
    this.telling = next;
    this.options.tell(wordsOf(next));
  }

  private changed(): void {
    const open = [...this.errands, ...this.working()];
    this.options.onState({ open: open.length, waits: open.some((e) => e.waits) });
    this.waitOn();
  }
}

function wordsOf({ again, text }: News): string {
  return again ? `You were interrupted while you told this. Say only what you have not said of it yet. ${text}` : text;
}

function textOf(request: string, outcome: Outcome): string {
  const of = `What you handed to the agent, "${request}", `;
  if (outcome.kind !== 'done') {
    return `${of}came to nothing. Say so, and why in a few plain words, ${inTheirLanguage()}: ${JSON.stringify(outcome.kind === 'failed' ? outcome.reason : outcome.kind)}`;
  }
  if (outcome.handedOn) {
    return `${of}is being worked on in a session of its own, and is not done. Say so in a sentence, ${inTheirLanguage()}, with what the agent said that the person must know `
      + `now. What comes of it comes to you by itself later; do not guess it. ${resultText(outcome.answer)}`;
  }
  return `${of}is done. ${howToTell()}${resultText(outcome.answer)}`;
}

function laterText(request: string, answer: string): string {
  const of = `News of what you handed to the agent, "${request}", which another session worked on. `;
  return answer === '' ? `${of}It ended, and the agent said nothing more of it. Say in a sentence, ${inTheirLanguage()}, that it ended and that its result stands in the conversation.`
    : `${of}It may tell of other work too. ${howToTell()}${resultText(answer)}`;
}

function requestsOf({ requests }: Record<string, unknown>): string[] {
  const all = (Array.isArray(requests) ? requests : [requests]).map((r) => (typeof r === 'string' ? r.trim().slice(0, MAX_REQUEST) : ''));
  return [...new Set(all.filter(Boolean))];
}

function givenUpText(givenUp: string[], since: string[]): string {
  const listed = (requests: string[]) => requests.map((r) => JSON.stringify(r)).join(', ');
  return `The person spoke on before you could hand this on, and it was not handed on: ${listed(givenUp)}. `
    + (since.length > 0 ? `Since then you handed on: ${listed(since)}. When that is the same thing said to its end, or more of it, it is settled: call carry_on and say nothing. ` : '')
    + 'When they took it back, call carry_on as well. Only when it is another thing that they still want, hand it on now with ask_agent.';
}

function howToTell(): string {
  return `Tell the person now what came of it, in a few sentences, ${inTheirLanguage()}. Say every figure exactly as it is given, and `
    + 'none that is not there. When it asks something back, ask the person, and hand their answer on. '
    + 'When this app itself was changed, the screen still shows it as it was: say that it must be opened again. ';
}

function resultText(answer: string): string {
  const cut = answer.length > MAX_ANSWER;
  return `${cut ? 'It is longer than this: say that the rest stands in the conversation. ' : ''}The agent's words: ${JSON.stringify(answer.slice(0, MAX_ANSWER))}`;
}

function waitingText(request: string, { kind, text }: Waiting): string {
  return `The agent works on "${request}" and waits for the person: ${kind === 'confirmation' ? 'something must be confirmed' : 'it asks a question'} `
    + 'in the conversation, which the button beside you on the screen opens. Say so in a sentence or two, '
    + `${inTheirLanguage()}. You cannot confirm or answer it, and neither can words said to you. What it is about: ${JSON.stringify(text.slice(0, MAX_ANSWER))}`;
}
