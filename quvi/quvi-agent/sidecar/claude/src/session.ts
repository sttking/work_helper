// The session the sidecar holds — one Claude session for one conversation, and the rule for who it talks to.
//
// The session outlives its connection: the agent attaches (an `open`), turns run, the agent may go away (a deploy, a crash)
// and a new one attaches to the same session. What the session says while nobody is attached is kept, up to a bound, and
// handed to the next connection. For an agent that numbers what it reads, an event is kept until the agent confirms it.
//
// This file does not import the SDK: `query` comes in as an argument, so the tests run it against a script.

import { randomUUID } from 'node:crypto';
import { imagesClosed, plainMentions, withoutImages } from './images.js';
import { keptEvents, type Reader } from './kept.js';
import { sessionOptions, mcpServers, ownToolsOff, type SessionConfig } from './options.js';
import { ASK_TOOL, Translator, type SdkMessage, type WireEvent } from './translate.js';
import { errorReply, isBad, parseRequest, type JsonObject, type Request } from './wire.js';

/** How long a withdrawal waits for Claude to say the words are in its queue. arbitrary. */
export const QUEUED_WAIT_MS = 3_000;

/** How long a stopped task may take to leave the live ones before its stop is answered as failed. arbitrary. */
export const STOPPED_WAIT_MS = 3_000;

/** The least time between two events that only say Claude still speaks. */
export const ACTIVE_EVERY_MS = 30_000;

/** What a connection is to the session: lines out, and an end. */
export interface Conn {
  write(obj: JsonObject): void;
  end(): void;
}

/** The part of the SDK's query handle the session uses. */
export interface QueryHandle extends AsyncIterable<SdkMessage> {
  interrupt(): Promise<unknown>;
  close(): void;
  setMcpServers?(servers: Record<string, unknown>): Promise<unknown>;
  setModel?(model: string): Promise<unknown>;
  /** The SDK has it and does not declare it. False: the message was not in Claude's queue. */
  cancelAsyncMessage?(uuid: string): Promise<boolean>;
  /** Moves the shell command or the sub-agent of one call to the background. False: that call is neither, or it has ended. */
  backgroundTasks?(toolUseId: string): Promise<boolean>;
  /** Ends one task; that it ended is told by the messages that follow. */
  stopTask?(taskId: string): Promise<void>;
}

/** What Claude Code can move to the background while it runs. */
const MOVABLE = new Set(['Bash', 'Agent', 'Task']);
/** A shell command can be moved only from 2 to 4 seconds after its call (claude-agent-sdk 0.3.354, seen by running it). */
const MOVABLE_WAIT_MS = 4_000;
const MOVABLE_ASK_MS = 250;
/** How long after a call ended by itself Claude may still take words at that boundary. arbitrary. */
const TAKEN_WAIT_MS = 1_000;

export type QueryFn = (params: { prompt: AsyncIterable<unknown>; options: Record<string, unknown> }) => QueryHandle;

export interface Deps {
  query: QueryFn;
  /** The sidecar's starting environment — read for names it passes on, never copied whole. */
  env: NodeJS.ProcessEnv;
  cwd: string;
  newSessionId: () => string;
  /** A UUID for words sent into a running turn — Claude names it when it takes them. */
  newMessageId?: () => string;
  now?: () => number;
  /** One line of log. Never a request body, a token or an environment value. */
  log?: (line: string) => void;
  /** How many processes the kernel has killed at the container's memory ceiling, ever; null where that cannot be read. */
  oomKills?: () => number | null;
  /** Told how many of Claude's background tasks run, whenever that changes. */
  onBackground?: (tasks: number) => void;
  /** Whether Claude has a whole record of that session. Left out, every record it is named is taken to be there. */
  hasRecord?: (sessionId: string) => boolean;
  /** In place of {@link QUEUED_WAIT_MS}. */
  queuedWaitMs?: number;
  /** In place of {@link MOVABLE_WAIT_MS}. */
  movableWaitMs?: number;
  /** In place of {@link STOPPED_WAIT_MS}. */
  stoppedWaitMs?: number;
  /** In place of {@link ACTIVE_EVERY_MS}. */
  activeEveryMs?: number;
  /** Names this process: its event numbers start again when it does. */
  newLife?: () => string;
  /** In place of the bounds of `kept.ts`. */
  keptMaxEvents?: number;
  keptMaxChars?: number;
}

/** How the SDK words a CLI that was killed rather than one that left. */
const KILLED = /\bSIGKILL\b/;

/**
 * What the call of an unanswered question returns when the person said something else instead of answering its card. The other
 * orchestrators return the same words: `Answer.NOT_YET` of the agent.
 */
export const NOT_YET =
  'Not answered yet. The person said something else instead, and it follows as their message. The card of this question stays ' +
  'open: when they answer it, the answer comes to you as their message. Now answer what they said. Do not take it as the answer ' +
  'to this question unless it plainly says so, do not choose for them, and do not ask the same thing again. Go on only with work ' +
  'that does not depend on the answer. When it is unclear whether they mean this question, leave the card and ask them once. If ' +
  'you are a sub-agent, end your work and report what could not be decided.';

type State = 'none' | 'idle' | 'running' | 'asking';

interface Pending {
  id: string;
  input: Record<string, unknown>;
  /** The question item as it was put to the person — the answer completes the same item. */
  item: JsonObject;
  resolve: (decision: Record<string, unknown>) => void;
}

/** A message queue the SDK reads as its prompt stream. `asGiven` makes what the SDK reads of a message. */
function inbox(asGiven: (m: unknown) => unknown) {
  const queue: unknown[] = [];
  let wake: (() => void) | null = null;
  let closed = false;
  return {
    push(m: unknown) {
      queue.push(m);
      wake?.();
      wake = null;
    },
    /** Takes back a message the SDK has not read yet. */
    drop(m: unknown): boolean {
      const at = queue.indexOf(m);
      if (at >= 0) queue.splice(at, 1);
      return at >= 0;
    },
    close() {
      closed = true;
      wake?.();
      wake = null;
    },
    async *[Symbol.asyncIterator](): AsyncGenerator<unknown> {
      for (;;) {
        while (queue.length) yield asGiven(queue.shift());
        if (closed) return;
        await new Promise<void>((r) => (wake = r));
      }
    },
  };
}

function userMessage(text: string) {
  return { type: 'user', message: { role: 'user', content: text }, parent_tool_use_id: null };
}

/** Words sent into a running turn that Claude has not taken yet. They stand in the conversation where it takes them. */
interface Untaken {
  uuid: string;
  text: string;
  message: unknown;
  /** They are in the live session's queue, not still held for a turn that waits to begin. */
  given: boolean;
  /** Claude said they are in its queue: from then on its answer to a cancel is what became of them. */
  queued: boolean;
  /** Claude dropped them. */
  dropped: boolean;
  /** A withdrawal of them is under way. */
  withdrawing: boolean;
}

const WORK_ENDED =
  '[The background work you left running was ended because this session had to be opened again. It will not report; the files are still there.]';

/** The lines that belong to a turn — one while no turn runs means Claude began a turn on its own. */
const TURN_TYPES = new Set(['assistant', 'user', 'stream_event', 'result']);

/** Why Claude Code wants a call approved, as it tells `canUseTool`. */
interface Approval {
  decisionReason?: string;
  blockedPath?: string;
}

// The SDK warns that the reason may carry terminal escapes.
const plain = (s: unknown) => (typeof s === 'string' ? s.replace(/\x1b\[[0-9;]*[A-Za-z]/g, '').trim() : '');

/**
 * The kind of the reason, for a log: never the reason itself, which quotes the command. The SDK's own `decisionReasonType`
 * would not do: the same removal is `safetyCheck` alone and `subcommandResults` as one part of a command.
 */
function reasonKind(why: Approval): 'removal' | 'other' | 'unknown' {
  const reason = plain(why.decisionReason);
  if (reason === '') return 'unknown';
  return /^Dangerous (rm|rmdir)\b/.test(reason) ? 'removal' : 'other';
}

/** What the model is told of a call that was refused for want of an approval. */
function refusal(toolName: string, why: Approval): string {
  const reason = plain(why.decisionReason);
  const path = plain(why.blockedPath);
  return [
    `Refused: Claude Code wants a person's approval for this ${toolName} call, and nobody can give it in this conversation.`,
    reason !== '' ? `Its reason: ${reason}` : 'It gave no reason, so the cause is not known.',
    ...(path !== '' ? [`Path: ${path}`] : []),
    'Nothing in this call was run. If it had several parts, the other parts did not run either.',
  ].join('\n');
}

/** A whole number from zero on, or null. */
const whole = (v: unknown): number | null => (Number.isSafeInteger(v) && (v as number) >= 0 ? (v as number) : null);

function isObject(v: unknown): v is Record<string, unknown> {
  return v != null && typeof v === 'object' && !Array.isArray(v);
}

interface AskedOption {
  label: string;
  description?: string;
  preview?: string;
}

interface Asked {
  header: string;
  question: string;
  options: AskedOption[];
  multiSelect?: boolean;
}

/** Claude's AskUserQuestion arguments as the question card draws them — quvi-data's shape, which is Claude's own, and Claude's `preview` beside it. */
function questionsOf(input: Record<string, unknown>): Asked[] {
  const list = Array.isArray(input.questions) ? input.questions : [];
  const out: Asked[] = [];
  for (const q of list) {
    if (!isObject(q) || typeof q.question !== 'string') continue;
    const options: AskedOption[] = [];
    for (const o of Array.isArray(q.options) ? q.options : []) {
      const label = isObject(o) && typeof o.label === 'string' ? o.label : typeof o === 'string' ? o : '';
      if (label === '') continue;
      const description = isObject(o) && typeof o.description === 'string' ? o.description.trim() : '';
      const option: AskedOption = description !== '' ? { label, description } : { label };
      // Kept as written, not trimmed: its line breaks and indents are the text (a draft, a drawing in characters).
      if (isObject(o) && typeof o.preview === 'string' && o.preview.trim() !== '') option.preview = o.preview;
      options.push(option);
    }
    const asked: Asked = { header: typeof q.header === 'string' ? q.header : '', question: q.question, options };
    if (q.multiSelect === true && options.length > 0) asked.multiSelect = true;
    out.push(asked);
  }
  return out;
}

/** One question's answer from the card: the picked labels and the written words, joined as the card writes them. */
function partWords(part: unknown): string {
  if (!isObject(part)) return '';
  const picked = Array.isArray(part.selected) ? part.selected.filter((s): s is string => typeof s === 'string') : [];
  const written = typeof part.text === 'string' ? part.text.trim() : '';
  return (written !== '' ? [...picked, written] : picked).join(', ');
}

/** Those of Claude's live tasks that are work: an ambient one is a watcher that is always there. */
function liveTasks(tasks: unknown): Record<string, unknown>[] {
  return Array.isArray(tasks) ? tasks.filter(isObject).filter((t) => t.ambient !== true) : [];
}

/** How much of a sub-agent's prompt is kept to be shown. arbitrary. */
const PROMPT_MAX = 2_000;

/** What Claude's messages said of a task, by the names of the wire. A field it did not say is absent. */
function saidOfTask(m: Record<string, unknown>): JsonObject {
  const usage = isObject(m.usage) ? m.usage : {};
  const said: JsonObject = {};
  const put = (name: string, v: unknown) => {
    if ((typeof v === 'string' && v !== '') || (typeof v === 'number' && Number.isFinite(v))) said[name] = v;
  };
  put('kind', m.task_type);
  put('title', m.description);
  put('agent', m.subagent_type);
  put('workflow', m.workflow_name);
  put('tokens', usage.total_tokens);
  put('toolCalls', usage.tool_uses);
  put('lastTool', m.last_tool_name);
  put('summary', m.summary);
  put('prompt', typeof m.prompt === 'string' ? m.prompt.slice(0, PROMPT_MAX) : undefined);
  return said;
}

export function createSession(deps: Deps) {
  const now = deps.now ?? Date.now;
  const log = deps.log ?? (() => undefined);
  const newMessageId = deps.newMessageId ?? randomUUID;

  let cfg: SessionConfig | null = null;
  /** The session was opened on a resume: Claude is asked for the record of `sessionId`, not for a new one. */
  let resume = false;
  /** The open session began with no record and has told no model totals yet: its first ones count from zero. */
  let totalsFromZero = false;
  let token: string | undefined;
  let waitingToken: string | undefined;
  let waitingInstructions: string | undefined;
  let waitingToolsOff: string[] | undefined;
  let waitingModel: string | undefined;
  /** The token the live session's relay connection was made with — another one, or none, is put on before a turn's words go in. */
  let appliedToken: string | undefined;
  /** The relay connection being made on the live session, if any. Never rejects. */
  let connecting: Promise<void> = Promise.resolve();
  /** The turn that has begun and whose words are not with Claude yet: the session is being opened or is reaching the relay. */
  let beginning: { messages: unknown[] } | null = null;
  let prepared: Promise<void> = Promise.resolve();

  let q: QueryHandle | null = null;
  let input: ReturnType<typeof inbox> | null = null;
  let openedWith = '';
  /** Claude Code's own tools the open session goes without. */
  let openedWithout: string[] = [];
  /** Claude has not been told yet that a reopening ended its background work. */
  let workEnded = false;
  let state: State = 'none';
  let owner: Reader | null = null;
  const life = (deps.newLife ?? randomUUID)();
  const kept = keptEvents(deps.keptMaxEvents, deps.keptMaxChars);
  /** The highest epoch an agent opened the session with. Whoever comes with a lower one has been replaced. */
  let epoch: number | null = null;
  let pending: Pending | null = null;
  /** Questions this session let through or withdrew. A restart empties it, and one answer then reaches the session as a message. */
  const settled = new Set<string>();
  let translator: Translator | null = null;
  let turnId: string | null = null;
  let interrupting = false;
  let turns = 0;
  let oomKillsBefore: number | null = null;
  let userMessages = 0;
  let untaken: Untaken[] = [];
  /** Withdrawals that wait for news of their words. */
  let onNews: (() => void)[] = [];
  /** What Claude keeps running between turns, as it last said. It says nothing when its process starts. */
  let backgroundTasks = 0;
  /** What Claude said of each task that has not ended. Those in the background are the ones `live` names. */
  const tasks = new Map<string, JsonObject>();
  let live: string[] = [];
  let questions = 0;
  let activeToldAt = 0;

  function emit(event: JsonObject): void {
    kept.add(event, owner);
  }

  /**
   * Much of what Claude sends gives the agent no event (a draft, thinking, a sub-agent's words). It is told now and then that
   * Claude still speaks, or it would take a long stretch of those for a turn that hangs.
   */
  function heard(): void {
    if (turnId == null || owner == null || Date.now() - activeToldAt < (deps.activeEveryMs ?? ACTIVE_EVERY_MS)) return;
    activeToldAt = Date.now();
    // Only of this moment: it is neither numbered nor kept.
    owner.conn.write({ type: 'active', turnId });
  }

  function setBackground(count: number): void {
    if (count === backgroundTasks) return;
    backgroundTasks = count;
    deps.onBackground?.(count);
    emit({ type: 'background', tasks: count });
  }

  function noBackground(): void {
    tasks.clear();
    live = [];
    setBackground(0);
  }

  function noteTask(m: SdkMessage): void {
    if (m.subtype === 'background_tasks_changed') {
      const work = liveTasks(m.tasks);
      const before = live;
      live = work.map((t) => String(t.task_id));
      // One can leave without its own end being told, as when its process ends.
      for (const id of before) if (!live.includes(id)) tasks.delete(id);
      for (const t of work) keepTask(String(t.task_id), saidOfTask(t));
      setBackground(work.length);
      return;
    }
    if (typeof m.task_id !== 'string') return;
    if (m.subtype === 'task_notification') {
      tasks.delete(m.task_id);
      live = live.filter((id) => id !== m.task_id);
    } else if (m.subtype === 'task_started' || m.subtype === 'task_progress') {
      // The description of a progress line says what the task does at that moment, not what it is.
      const { title, ...rest } = saidOfTask(m);
      keepTask(m.task_id, m.subtype === 'task_started' && title != null ? { title, ...rest } : rest);
    }
  }

  function keepTask(id: string, said: JsonObject): void {
    tasks.set(id, { ...(tasks.get(id) ?? { startedAt: now() }), ...said });
  }

  function startTurn(): string {
    turns += 1;
    turnId = `t${turns}`;
    translator = new Translator(turnId, now, () => interrupting);
    interrupting = false;
    state = 'running';
    oomKillsBefore = deps.oomKills?.() ?? null;
    activeToldAt = Date.now();
    emit({ type: 'turn.started', turnId });
    return turnId;
  }

  function endTurn(status: string, extra: JsonObject = {}): void {
    if (turnId != null) emit({ type: 'turn.completed', turnId, status, ...extra });
    turnId = null;
    translator = null;
    interrupting = false;
    state = 'idle';
  }

  function userItem(text: string, joined: boolean): void {
    userMessages += 1;
    emit({
      type: 'item.completed',
      turnId: turnId ?? '',
      item: { type: 'userMessage', id: `u${userMessages}`, text, joined },
    });
  }

  function news(): void {
    const waiting = onNews;
    onNews = [];
    for (const wake of waiting) wake();
  }

  function setUntaken(next: Untaken[]): void {
    untaken = next;
    news();
    emit({ type: 'untaken', texts: untaken.map((w) => w.text) });
  }

  /** Words for the next tool boundary, under a name of their own. */
  function waitingWords(text: string): Untaken {
    const uuid = newMessageId();
    const message = { ...userMessage(text), priority: 'next', uuid };
    return { uuid, text, message, given: beginning == null, queued: false, dropped: false, withdrawing: false };
  }

  function join(text: string): Untaken {
    const words = waitingWords(text);
    if (beginning) beginning.messages.push(words.message);
    else input?.push(words.message);
    setUntaken([...untaken, words]);
    return words;
  }

  /** Until Claude said that it holds the words or dropped them, they wait no more, or the time is over. */
  async function untilQueued(words: Untaken): Promise<void> {
    const deadline = Date.now() + (deps.queuedWaitMs ?? QUEUED_WAIT_MS);
    while (untaken.includes(words) && !words.queued && !words.dropped && Date.now() < deadline) {
      await new Promise<void>((wake) => {
        const timer = setTimeout(wake, deadline - Date.now());
        onNews.push(() => {
          clearTimeout(timer);
          wake();
        });
      });
    }
  }

  /** Claude tells what became of a message in its queue. */
  function lifecycle(uuid: unknown, became: unknown): void {
    const words = untaken.find((w) => w.uuid === uuid);
    if (words == null) return;
    if (became === 'queued') words.queued = true;
    if (became === 'cancelled') {
      if (words.withdrawing) {
        words.dropped = true;
      } else {
        // Claude can drop words along with others that were withdrawn, or after it answered that it did not: their person was
        // told that they wait, so they are given again.
        const again = waitingWords(words.text);
        untaken = untaken.map((w) => (w === words ? again : w));
        input?.push(again.message);
      }
    }
    news();
  }

  /**
   * Takes back words Claude has not taken. True once they can no longer reach it; false when they were taken, or stand in the
   * conversation already.
   */
  async function withdraw(text: string): Promise<boolean> {
    // Of the same words sent twice the last goes: the first to be taken is the first sent.
    const words = untaken.filter((w) => w.text === text && !w.withdrawing).at(-1);
    if (words == null) return false;
    const waits = () => untaken.includes(words);
    const gone = () => {
      setUntaken(untaken.filter((w) => w !== words));
      return true;
    };
    if (!words.given) {
      if (beginning) beginning.messages = beginning.messages.filter((m) => m !== words.message);
      return gone();
    }
    if (input?.drop(words.message)) return gone();
    words.withdrawing = true;
    try {
      // Asked before the words are in its queue, Claude answers that it withdrew nothing and may still drop them later.
      await untilQueued(words);
      if (!waits()) return false;
      if (!words.queued && !words.dropped) throw new Error('Claude has not said that it holds the words');
      const cancelled = words.dropped || (await q?.cancelAsyncMessage?.(words.uuid)) === true;
      if (!waits()) return false;
      return cancelled || words.dropped ? gone() : false;
    } finally {
      words.withdrawing = false;
      // Dropped while the answer was lost: they are withdrawn all the same.
      if (words.dropped && waits()) gone();
    }
  }

  /** Whether the words that wait are taken, or their turn is over, within a short time. */
  async function untilTaken(turn: string | null): Promise<boolean> {
    const deadline = Date.now() + TAKEN_WAIT_MS;
    while (untaken.length > 0 && turn === turnId && Date.now() < deadline) await new Promise((r) => setTimeout(r, 20));
    return untaken.length === 0 || turn !== turnId;
  }

  /**
   * Ends the calls the turn waits for by moving their work to the background, so that Claude takes the waiting words now, in the
   * same turn. False when it writes or runs something that cannot be moved.
   */
  async function yieldToWords(): Promise<boolean> {
    const on = q;
    const turn = turnId;
    const calls = translator?.openCalls() ?? [];
    if (state !== 'running' || beginning || !on?.backgroundTasks || untaken.length === 0) return false;
    if (calls.length === 0 || !calls.every((c) => MOVABLE.has(c.name))) return false;
    // A call's end is the boundary where Claude takes words: ended before they are in its queue, it would go on without them.
    for (const words of untaken) await untilQueued(words);
    if (on !== q || turn !== turnId) return true;
    const deadline = Date.now() + (deps.movableWaitMs ?? MOVABLE_WAIT_MS);
    let left = calls;
    let anyMoved = false;
    for (;;) {
      const moved = await Promise.all(left.map((c) => on.backgroundTasks!(c.id)));
      anyMoved ||= moved.includes(true);
      const open = new Set(translator?.openCalls().map((c) => c.id));
      left = left.filter((c, i) => !moved[i] && open.has(c.id));
      if (turn !== turnId || (left.length === 0 && anyMoved)) return true;
      // The calls ended by themselves, maybe before the words were in the queue: then Claude went on without them.
      if (left.length === 0) return untilTaken(turn);
      if (Date.now() >= deadline) return false;
      await new Promise((r) => setTimeout(r, MOVABLE_ASK_MS));
    }
  }

  /** Claude took these words into the model's context: at a tool boundary, or as the opening of a turn of their own. */
  function took(uuids: unknown[]): void {
    const taken = untaken.filter((w) => uuids.includes(w.uuid));
    if (taken.length === 0) return;
    const opens = state === 'idle';
    if (opens) startTurn();
    taken.forEach((w, i) => userItem(w.text, !(opens && i === 0)));
    setUntaken(untaken.filter((w) => !taken.includes(w)));
  }

  /** Claude will not take what is left: the words stay in the conversation, and the person is told. */
  function keepUntaken(): void {
    if (untaken.length === 0) return;
    if (turnId == null) startTurn();
    for (const w of untaken) userItem(w.text, true);
    emit({
      type: 'notice',
      turnId: turnId ?? '',
      level: 'warn',
      code: 'untaken',
      count: untaken.length,
      text: `${untaken.length} message(s) sent while the turn ran did not reach Claude. Send them again if they still matter.`,
    });
    setUntaken([]);
  }

  /** The model asks the person. Any other call here is one Claude Code wants approved, which nobody can do: it is refused. */
  async function canUseTool(
    toolName: string,
    toolInput: Record<string, unknown>,
    options: { toolUseID?: string; signal?: AbortSignal } & Approval = {},
  ): Promise<Record<string, unknown>> {
    if (toolName !== ASK_TOOL) {
      const reason = reasonKind(options);
      log(`permission request for ${toolName} refused (${reason})`);
      // This process's log stays in the container; the agent's log is where refusals are counted.
      emit({ type: 'refused', tool: toolName, reason });
      return { behavior: 'deny', message: refusal(toolName, options) };
    }
    if (isObject(toolInput.answers)) return { behavior: 'allow', updatedInput: toolInput };
    if (pending) {
      return { behavior: 'deny', message: 'Not asked: a question is already waiting. Ask one question at a time.' };
    }
    const asked = questionsOf(toolInput);
    questions += 1;
    const id = options.toolUseID ?? `q${questions}`;
    const single = asked.length === 1;
    const prompt = single ? asked[0].question : asked.map((x, i) => `${i + 1}. ${x.question}`).join('\n');
    const item: JsonObject = {
      type: 'question',
      id,
      prompt,
      options: single ? asked[0].options.map((o) => o.label) : [],
      allowFreeText: true,
      questions: asked as unknown as JsonObject[],
    };
    return new Promise((resolve) => {
      pending = { id, input: toolInput, item, resolve };
      state = 'asking';
      options.signal?.addEventListener('abort', () => {
        if (pending?.id !== id) return;
        settled.add(id);
        pending = null;
        state = 'running';
        resolve({ behavior: 'deny', message: 'The question was withdrawn.' });
      });
      emit({ type: 'item.started', turnId: turnId ?? '', item });
    });
  }

  /** A message as Claude is given it: while images are closed, no file it mentions is opened with it. */
  function asGiven(m: unknown): unknown {
    if (!imagesClosed(cfg?.toolsOff)) return m;
    const said = m as ReturnType<typeof userMessage>;
    return { ...said, message: { ...said.message, content: plainMentions(said.message.content) } };
  }

  /** What Claude's own tool returned, on its way to the model. The turn's setting counts, not the one the session was opened with. */
  async function onToolResult(result: { tool_name: string; tool_input: unknown; tool_response: unknown }): Promise<Record<string, unknown>> {
    if (!imagesClosed(cfg?.toolsOff)) return {};
    const updatedToolOutput = withoutImages(result.tool_name, result.tool_input, result.tool_response);
    return updatedToolOutput === undefined ? {} : { hookSpecificOutput: { hookEventName: 'PostToolUse', updatedToolOutput } };
  }

  /** The one MCP server is the relay; a server's own question (an elicitation) is the relay's to ask, so it is declined. */
  async function onElicitation(): Promise<Record<string, unknown>> {
    emit({ type: 'notice', turnId: turnId ?? '', level: 'debug', text: 'claude: an MCP elicitation was declined' });
    return { action: 'decline' };
  }

  /**
   * Answers the pending call. A card that sent one answer per question gives each question its own; otherwise every
   * question gets the same words.
   */
  function answerPending(selected: string[], text: string | undefined, parts?: unknown[]): void {
    const p = pending;
    if (!p) return;
    pending = null;
    settled.add(p.id);
    state = 'running';
    const words = [selected.join(', '), text ?? ''].filter((w) => w !== '').join(' — ');
    const asked = questionsOf(p.input);
    const perQuestion = parts != null && parts.length === asked.length;
    const answers: Record<string, string> = {};
    asked.forEach((x, i) => {
      answers[x.question] = perQuestion ? partWords(parts[i]) : words;
    });
    p.resolve({ behavior: 'allow', updatedInput: { ...p.input, answers } });
    const shown = text ?? words;
    emit({ type: 'item.completed', turnId: turnId ?? '', item: shown !== '' ? { ...p.item, answer: shown } : p.item });
  }

  /** The turn goes on without the answer, and the card stays open for it. */
  async function leavePendingOpen(words: Untaken): Promise<void> {
    const p = pending;
    if (!p) return;
    pending = null;
    settled.add(p.id);
    state = 'running';
    emit({ type: 'item.completed', turnId: turnId ?? '', item: { ...p.item, async: true } });
    // The call's end is the boundary where Claude takes words: released before they are in its queue, it would go on without them.
    await untilQueued(words);
    p.resolve({ behavior: 'deny', message: NOT_YET });
  }

  /** What a session is opened with and keeps: a change of any needs a new one. */
  function openKey(c: SessionConfig): string {
    return JSON.stringify([c.instructions ?? '', c.effort ?? '', [...(c.toolsOff ?? [])].sort()]);
  }

  /**
   * Whether the session is reopened before the next turn. Closing it ends the background work, so a change waits until that is
   * over — but not a tool turned off, which work that never ends would keep in Claude's hands. Changed instructions are not given
   * with the words meanwhile: they carry the speaker's Memory, and words stay in the record another person's turn goes on with.
   */
  function mustReopen(c: SessionConfig): boolean {
    if (openedWith === openKey(c)) return false;
    return backgroundTasks === 0 || ownToolsOff(c.toolsOff).some((name) => !openedWithout.includes(name));
  }

  /** The opening words of a turn, with the news that a reopening ended the background work. */
  function withNews(text: string): string {
    // Text after a command would become its arguments: the next turn's words carry it.
    if (!workEnded || text.startsWith('/')) return text;
    workEnded = false;
    return `${text}\n\n${WORK_ENDED}`;
  }

  const recorded = (sessionId: string): boolean => deps.hasRecord?.(sessionId) ?? true;

  function open(): QueryHandle | null {
    if (!cfg) return null;
    // Claude refuses to resume a record that is not there, on every try. A session that ended before its first message left none.
    const goesOn = resume && recorded(cfg.sessionId);
    noBackground();
    input = inbox(asGiven);
    q = deps.query({
      prompt: input,
      options: sessionOptions(cfg, goesOn, deps.env, { canUseTool, onElicitation, onToolResult }),
    });
    // What the closed session had queued and not taken goes to the one that replaces it.
    for (const w of untaken) {
      if (!w.given) continue;
      w.queued = false;
      input.push(w.message);
    }
    appliedToken = undefined;
    openedWith = openKey(cfg);
    openedWithout = ownToolsOff(cfg.toolsOff);
    totalsFromZero = !goesOn;
    // From now on a reopening is a resume.
    resume = true;
    void pump(q);
    log('claude session opened');
    return q;
  }

  async function pump(thisQ: QueryHandle): Promise<void> {
    try {
      for await (const m of thisQ) {
        if (thisQ !== q) return;
        heard();
        if (m.type === 'system') noteTask(m);
        if (m.type === 'system' && m.subtype === 'background_tasks_changed') continue;
        if (m.type === 'command_lifecycle') {
          lifecycle(m.command_uuid, m.state);
          continue;
        }
        // Claude echoes every message as it takes it. Only ours is news, and an echo of anything else begins no turn.
        if (m.type === 'user' && m.isReplay === true) {
          took([m.uuid]);
          continue;
        }
        // The result names all the turn took, so words whose echo never came are not left waiting.
        if (m.type === 'result' && Array.isArray(m.user_message_uuids)) took(m.user_message_uuids);
        if (state === 'idle') {
          if (!TURN_TYPES.has(String(m.type))) continue;
          startTurn();
        }
        if (translator == null) continue;
        const { events, ended } = translator.message(m);
        for (const e of events) {
          if (e.type === 'usage' && e.models != null) {
            if (totalsFromZero) e.fromZero = true;
            totalsFromZero = false;
          }
          emit(e);
        }
        // While a turn waits to begin, an end is that of work Claude did on its own, not of the person's turn.
        if (ended && beginning == null) {
          endTurn(ended.status, {
            ...(ended.error != null ? { error: ended.error } : {}),
            ...(ended.apiErrorStatus != null ? { apiErrorStatus: ended.apiErrorStatus } : {}),
          });
        }
      }
      if (thisQ === q) fail('the claude session ended');
    } catch (e) {
      if (thisQ === q) fail(e instanceof Error ? e.message : String(e));
    }
  }

  /** The session is gone: the turn it was running fails, and the next request resumes it. */
  function fail(message: string): void {
    // Both signs are needed: a command killed at the ceiling leaves Claude running, and a kill has other senders.
    const killed = oomKillsBefore != null && KILLED.test(message) ? (deps.oomKills?.() ?? 0) - oomKillsBefore : 0;
    log(`claude session failed: ${message}${killed > 0 ? ` (out of memory, ${killed} killed in this turn)` : ''}`);
    if (pending) {
      pending.resolve({ behavior: 'deny', message: 'The session ended.' });
      settled.add(pending.id);
      pending = null;
    }
    beginning = null;
    keepUntaken();
    if (turnId != null) endTurn('failed', { error: message, ...(killed > 0 ? { reason: 'out_of_memory' } : {}) });
    noBackground();
    input?.close();
    q = null;
    input = null;
    state = 'idle';
  }

  /** Connects the live session to the relay with the turn's token, unless it already stands on that token. */
  async function putRelay(on: QueryHandle): Promise<void> {
    if (!cfg || token == null || appliedToken === token) return;
    const next = token;
    // A connection that could not be made leaves none that is known to stand.
    if (on === q) appliedToken = undefined;
    await on.setMcpServers?.(mcpServers(cfg.relayUrl, next));
    if (on === q) appliedToken = next;
  }

  /**
   * The token that stays on the live session instead of the one just handed over: another relay connection cuts a running
   * sub-agent off its tools for good. Only one the agent still answers for stays, and only on a session that is not reopened.
   */
  function tokenToKeep(held: string[], c: SessionConfig): string | undefined {
    if (!q || backgroundTasks === 0 || appliedToken == null || mustReopen(c)) return undefined;
    return held.includes(appliedToken) ? appliedToken : undefined;
  }

  /** Puts the config and credentials the next turn needs on the session: opens it, or reopens it between turns. */
  async function prepare(): Promise<void> {
    if (!cfg) return;
    if (waitingToken != null) token = waitingToken;
    waitingToken = undefined;
    if (waitingInstructions != null) cfg = { ...cfg, instructions: waitingInstructions };
    waitingInstructions = undefined;
    if (waitingToolsOff != null) cfg = { ...cfg, toolsOff: waitingToolsOff };
    waitingToolsOff = undefined;
    if (waitingModel != null) cfg = { ...cfg, model: waitingModel };
    waitingModel = undefined;
    if (q && mustReopen(cfg)) {
      // The system prompt, the effort and the tools turned off are fixed when a session opens: a change reopens it, between turns.
      if (backgroundTasks > 0) {
        workEnded = true;
        emit({
          type: 'notice',
          turnId: turnId ?? '',
          level: 'warn',
          code: 'background_ended',
          text: 'Background work left running was ended because a tool was turned off and the conversation had to be opened again; the files are still there.',
        });
      }
      const old = q;
      q = null;
      input?.close();
      old.close();
      // A connection still being made belongs to the closed session; nothing here waits for it.
      connecting = Promise.resolve();
    }
    if (!q) {
      const opened = open();
      if (opened == null) return;
      try {
        await putRelay(opened);
      } catch (e) {
        // A session without its relay must not take the turn: the next one opens it again.
        if (q === opened) {
          q = null;
          input?.close();
        }
        opened.close();
        throw e;
      }
      return;
    }
    const live = q;
    await connecting;
    await putRelay(live);
    // 'default' is what a session opened with no model runs, so a model that was dropped goes back to it.
    await live.setModel?.(cfg.model != null && cfg.model !== '' ? cfg.model : 'default').catch(() => undefined);
  }

  /** A turn of these words, in the order they were sent. */
  function openTurn(texts: string[]): void {
    startTurn();
    texts.forEach((text, i) => userItem(text, i > 0));
    begin(texts.join('\n\n'));
  }

  /**
   * Hands a begun turn's words to Claude once the session stands. It runs beside the requests, not in their line: the relay
   * answers when the servers behind it do, and a stop, a joined message or the next turn's token must not wait for that.
   */
  function begin(text: string): void {
    const opening = userMessage(text);
    const mine = { messages: [opening] as unknown[] };
    beginning = mine;
    prepared = prepared
      .then(() => (beginning === mine ? prepare() : undefined))
      .then(
        () => {
          if (beginning !== mine) return;
          beginning = null;
          opening.message.content = withNews(text);
          for (const m of mine.messages) input?.push(m);
          for (const w of untaken) w.given = true;
        },
        (e) => {
          const message = e instanceof Error ? e.message : String(e);
          log(`the session could not take the turn: ${message}`);
          if (beginning !== mine) return;
          beginning = null;
          keepUntaken();
          endTurn('failed', { error: message });
        },
      );
  }

  function status(id: string): JsonObject {
    return {
      type: 'status',
      id,
      state,
      ...(cfg ? { orchestratorSessionId: cfg.sessionId } : {}),
      ...(turnId != null ? { turnId } : {}),
    };
  }

  // ── ops ────────────────────────────────────────────────────────────────────────────────────────────────────────────

  /** Ends the session held here and forgets it, so that the next open begins a new record. */
  function startOver(): void {
    log(`the session held here is ended for a new record, state=${state}`);
    if (pending) {
      pending.resolve({ behavior: 'deny', message: 'The session ended.' });
      settled.add(pending.id);
      pending = null;
    }
    const old = q;
    q = null;
    input?.close();
    input = null;
    old?.close();
    beginning = null;
    // What the closed session was still being given must not hold up the new one.
    prepared = Promise.resolve();
    connecting = Promise.resolve();
    setUntaken([]);
    noBackground();
    turnId = null;
    translator = null;
    interrupting = false;
    workEnded = false;
    token = waitingToken = appliedToken = undefined;
    waitingInstructions = undefined;
    waitingToolsOff = undefined;
    waitingModel = undefined;
    // An answer from the old record would pass for the new one's.
    kept.forget();
    cfg = null;
    state = 'none';
  }

  function opOpen(conn: Conn, req: Request): void {
    const relay = req.relay as { url: string };
    const wanted = typeof req.orchestratorSessionId === 'string' && req.orchestratorSessionId !== '' ? req.orchestratorSessionId : null;
    if (cfg && (cfg.conversationId !== req.conversationId || (wanted != null && wanted !== cfg.sessionId))) {
      conn.write(errorReply(req.id, 'session_mismatch', 'this sidecar holds another conversation'));
      return;
    }
    const named = whole(req.ownerEpoch);
    if (named != null && epoch != null && named < epoch) {
      conn.write(errorReply(req.id, 'stale_owner', 'another agent has taken this session over'));
      return;
    }
    if (named != null) epoch = named;
    if (cfg && wanted == null && req.newRecord === true) startOver();
    const attached = cfg != null;
    const str = (v: unknown) => (typeof v === 'string' && v !== '' ? v : undefined);
    if (!cfg) {
      resume = wanted != null;
      cfg = {
        conversationId: String(req.conversationId),
        sessionId: wanted ?? deps.newSessionId(),
        relayUrl: relay.url,
        model: str(req.model),
        effort: str(req.effort),
        instructions: str(req.instructions),
        cwd: str(req.cwd) ?? deps.cwd,
      };
      state = 'idle';
    } else {
      // The conversation's settings are read again at each attach; they take effect at the next turn.
      cfg = {
        ...cfg,
        relayUrl: relay.url,
        // The adapter names the model and the effort at every attach it has them: a name left out means the person or the
        // deployment dropped it, so what this sidecar was opened with must not stay.
        model: str(req.model),
        effort: str(req.effort),
        instructions: str(req.instructions) ?? cfg.instructions,
      };
    }
    if (owner && owner.conn !== conn) {
      owner.conn.write({ type: 'detached', reason: 'replaced' });
      owner.conn.end();
    }
    const recordMissing = wanted != null && !recorded(wanted);
    if (recordMissing) log('the record the session was to go on with is not there or was cut; the next message begins a new one');
    const numbered = req.numbered === true;
    owner = { conn, numbered };
    conn.write({
      type: 'opened',
      id: req.id,
      orchestratorSessionId: cfg.sessionId,
      attached,
      state,
      // An agent gives the instructions another way to a sidecar that does not say this.
      takesInstructions: true,
      takesToolsOff: true,
      takesViewOff: true,
      takesWithdraw: true,
      takesYield: true,
      tellsActivity: true,
      // The agent then gives the conversation so far with the next words.
      ...(recordMissing ? { recordMissing: true } : {}),
      ...(backgroundTasks > 0 ? { backgroundTasks } : {}),
      ...(untaken.length > 0 ? { untaken: untaken.map((w) => w.text) } : {}),
      ...(turnId != null ? { turnId } : {}),
      // Told only to an agent that asked: its absence is how the agent knows a sidecar that does not number.
      ...(numbered ? { life } : {}),
    });
    kept.handTo(owner, req.life === life ? whole(req.afterSeq) : null);
  }

  function opAck(conn: Conn, req: Request): void {
    const seq = whole(req.seq) ?? 0;
    if (seq > kept.last) {
      conn.write(errorReply(req.id, 'bad_request', 'no event has this seq yet'));
      return;
    }
    kept.confirm(seq);
    conn.write({ type: 'acked', id: req.id });
  }

  /** Once agents name their epoch, one that was replaced moves nothing: its close would end the turn its successor runs. */
  function replaced(conn: Conn): boolean {
    return epoch != null && owner?.conn !== conn;
  }

  function opSay(conn: Conn, req: Request): void {
    const text = String(req.text);
    if (!cfg || state === 'none') {
      conn.write(errorReply(req.id, 'no_session', 'open the session first'));
      return;
    }
    if (state === 'asking') {
      const words = join(text);
      conn.write({ type: 'said', id: req.id, mode: 'joined' });
      // Not waited for: Claude's word that it holds them must not keep a stop waiting.
      void leavePendingOpen(words);
      return;
    }
    if (state === 'running') {
      // Counted before the answer: who was told the words joined must find them waiting.
      join(text);
      conn.write({ type: 'said', id: req.id, mode: 'joined' });
      return;
    }
    // The person's words stand before anything is waited for.
    conn.write({ type: 'said', id: req.id, mode: 'started' });
    openTurn([text]);
  }

  function opAnswer(conn: Conn, req: Request): void {
    const questionId = String(req.questionId);
    const selected = Array.isArray(req.selected) ? req.selected.filter((s): s is string => typeof s === 'string') : [];
    const text = typeof req.text === 'string' && req.text !== '' ? req.text : undefined;
    const parts = Array.isArray(req.answers) ? (req.answers as unknown[]) : undefined;
    if (pending && pending.id === questionId) {
      conn.write({ type: 'answered', id: req.id });
      answerPending(selected, text, parts);
      return;
    }
    // An answer that comes late, from the other place the same card stands, is refused: as a message it would run the work
    // twice, or start again what the person stopped.
    if (state === 'idle' && !settled.has(questionId)) {
      settled.add(questionId);
      // The session no longer holds the question (it restarted): the answer reaches it as a message.
      const words = [
        'These are the answers to the question asked earlier (the session restarted, so they come as a message, not as a tool result).',
        selected.length ? `selected: ${selected.join(', ')}` : '',
        text ?? '',
      ]
        .filter((l) => l !== '')
        .join('\n');
      opSay(conn, { ...req, op: 'say', text: words });
      return;
    }
    conn.write(errorReply(req.id, 'unknown_question', 'no such question is waiting'));
  }

  async function opWithdraw(conn: Conn, req: Request): Promise<void> {
    try {
      const withdrawn = await withdraw(String(req.text));
      conn.write({ type: 'withdrawn', id: req.id, withdrawn });
    } catch (e) {
      conn.write(errorReply(req.id, 'withdraw_failed', e instanceof Error ? e.message : String(e)));
    }
  }

  async function opYield(conn: Conn, req: Request): Promise<void> {
    let yielded = false;
    try {
      yielded = await yieldToWords();
    } catch (e) {
      log(`could not move the running work to the background: ${e instanceof Error ? e.message : String(e)}`);
    }
    conn.write({ type: 'yielded', id: req.id, yielded });
  }

  function opTasks(conn: Conn, req: Request): void {
    conn.write({ type: 'tasks', id: req.id, tasks: live.map((id) => ({ id, ...tasks.get(id) })) });
  }

  async function opStopTask(conn: Conn, req: Request): Promise<void> {
    const id = String(req.taskId);
    const on = q;
    if (!on?.stopTask || !live.includes(id)) {
      conn.write({ type: 'taskStopped', id: req.id, stopped: false });
      return;
    }
    try {
      await on.stopTask(id);
      // Whoever reads the tasks after the answer is not to find the one that was stopped.
      const deadline = Date.now() + (deps.stoppedWaitMs ?? STOPPED_WAIT_MS);
      while (on === q && live.includes(id) && Date.now() < deadline) await new Promise((r) => setTimeout(r, 20));
      if (on === q && live.includes(id)) conn.write(errorReply(req.id, 'stop_failed', 'the task still runs'));
      else conn.write({ type: 'taskStopped', id: req.id, stopped: true });
    } catch (e) {
      conn.write(errorReply(req.id, 'stop_failed', e instanceof Error ? e.message : String(e)));
    }
  }

  async function opInterrupt(conn: Conn, req: Request): Promise<void> {
    const wasRunning = state === 'running' || state === 'asking';
    if (beginning) {
      // Claude has not been given the words: the turn ends here, and what was being prepared serves the next one.
      beginning = null;
      const left = untaken.filter((w) => !w.given);
      endTurn('interrupted');
      if (left.length > 0) {
        setUntaken(untaken.filter((w) => w.given));
        openTurn(left.map((w) => w.text));
      }
    } else if (wasRunning) {
      interrupting = true;
      if (pending) {
        settled.add(pending.id);
        pending.resolve({ behavior: 'deny', message: 'The person stopped this turn.' });
        pending = null;
        state = 'running';
      }
      try {
        await q?.interrupt();
      } catch (e) {
        log(`interrupt failed: ${e instanceof Error ? e.message : String(e)}`);
      }
    }
    conn.write({ type: 'interrupted', id: req.id, wasRunning });
  }

  function opRefresh(conn: Conn, req: Request): void {
    const held = Array.isArray(req.heldTokens) ? req.heldTokens.filter((t): t is string => typeof t === 'string') : [];
    const told = typeof req.instructions === 'string' && req.instructions !== '' ? req.instructions : undefined;
    const off = Array.isArray(req.toolsOff) ? req.toolsOff.filter((n): n is string => typeof n === 'string') : [];
    const model = typeof req.model === 'string' ? req.model : undefined;
    const instructions = told ?? waitingInstructions ?? cfg?.instructions;
    const keep = cfg ? tokenToKeep(held, { ...cfg, instructions, toolsOff: off }) : undefined;
    // Said once and kept to: the agent takes the token it handed over back, whether or not the work ends before the turn begins.
    const next = keep ?? String(req.token);
    const kept: JsonObject = keep != null ? { kept: true } : {};
    // A swap under a running turn would reconnect the relay beneath a call that is waiting on the person; it waits for the
    // turn's end and goes on at the next turn's start.
    if (state === 'running' || state === 'asking') {
      waitingToken = next;
      waitingInstructions = told ?? waitingInstructions;
      waitingToolsOff = off;
      waitingModel = model ?? waitingModel;
      conn.write({ type: 'refreshed', id: req.id, applied: false, ...kept });
      return;
    }
    token = next;
    waitingToken = undefined;
    if (told != null && cfg) cfg = { ...cfg, instructions: told };
    waitingInstructions = undefined;
    if (cfg) cfg = { ...cfg, toolsOff: off };
    waitingToolsOff = undefined;
    if (model != null && cfg) cfg = { ...cfg, model };
    waitingModel = undefined;
    // The answer does not wait for the relay: the agent asks for this while it opens a turn, and the relay is the agent's own.
    // A session about to be reopened is given no token: the one that replaces it gets it.
    if (q && cfg && !mustReopen(cfg)) {
      const live = q;
      connecting = connecting
        .then(() => putRelay(live))
        .catch((e) => log(`could not put the turn's token on the session: ${e instanceof Error ? e.message : String(e)}`));
    }
    conn.write({ type: 'refreshed', id: req.id, applied: true, ...kept });
  }

  function opClose(conn: Conn, req: Request): 'exit' {
    if (pending) {
      pending.resolve({ behavior: 'deny', message: 'The session ended.' });
      settled.add(pending.id);
      pending = null;
    }
    beginning = null;
    if (turnId != null) keepUntaken();
    input?.close();
    q?.close();
    q = null;
    state = 'none';
    conn.write({ type: 'closed', id: req.id });
    return 'exit';
  }

  let chain: Promise<unknown> = Promise.resolve();

  return {
    /** One request line from a connection. Requests run one at a time, in the order they came; a close waits for none. */
    handle(conn: Conn, line: string): Promise<'exit' | undefined> {
      // An interrupt a hung Claude never answers would keep the close behind it, and the session with it.
      const first = parseRequest(line);
      // One whose connection is not the owner's waits its turn: its own `open` may still be in the line.
      if (!isBad(first) && first.op === 'close' && !replaced(conn)) {
        log(`op close state=${state}`);
        return Promise.resolve(opClose(conn, first));
      }
      const run = chain.then(async (): Promise<'exit' | undefined> => {
        const req = parseRequest(line);
        if (isBad(req)) {
          conn.write(errorReply(req.id, req.code, req.message));
          return undefined;
        }
        log(`op ${req.op} state=${state}`);
        if (req.op !== 'open' && req.op !== 'status' && replaced(conn)) {
          conn.write(errorReply(req.id, 'stale_owner', 'another agent has taken this session over'));
          return undefined;
        }
        try {
          switch (req.op) {
            case 'close':
              return opClose(conn, req);
            case 'open':
              opOpen(conn, req);
              return undefined;
            case 'ack':
              opAck(conn, req);
              return undefined;
            case 'say':
              opSay(conn, req);
              return undefined;
            case 'answer':
              opAnswer(conn, req);
              return undefined;
            case 'interrupt':
              await opInterrupt(conn, req);
              return undefined;
            case 'withdraw':
              // Not in the requests' line: it may wait for Claude, and a stop must not wait behind it.
              void opWithdraw(conn, req);
              return undefined;
            case 'yield':
              // Not in the requests' line either: a stop must not wait behind it.
              void opYield(conn, req);
              return undefined;
            case 'tasks':
              opTasks(conn, req);
              return undefined;
            case 'stopTask':
              // Not in the requests' line either: a stop of the turn must not wait behind it.
              void opStopTask(conn, req);
              return undefined;
            case 'refreshTurnCredentials':
              opRefresh(conn, req);
              return undefined;
            case 'status':
              conn.write(status(req.id));
              return undefined;
          }
        } catch (e) {
          conn.write(errorReply(req.id, 'session_failed', e instanceof Error ? e.message : String(e)));
          return undefined;
        }
      });
      chain = run.catch(() => undefined);
      return run;
    },
    /** A connection went away. Its turn goes on; what follows is kept for the next one. */
    detach(conn: Conn): void {
      if (owner?.conn === conn) owner = null;
    },
    /** Nobody is attached and nothing runs — the daemon may leave when this has held for long enough. */
    get quiet(): boolean {
      return owner == null && state !== 'running' && state !== 'asking';
    },
    get state(): State {
      return state;
    },
  };
}

export type { WireEvent };
