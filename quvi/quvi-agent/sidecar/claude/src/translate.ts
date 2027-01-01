// Claude's stream (the SDK's messages) → orchestrator-wire events, for one turn. A pure translation: no session state, no
// clock of its own, nothing is judged here — what Claude said of an outage goes up as it was said, and the adapter reads it
// (one judgement, in one place).
//
// What the server of q-play reads of this stream (`ClaudeStreamJson`) is the reference for which lines count; the table of
// kinds is the adapter design's §4 Claude column.

import type { JsonObject } from './wire.js';

export type SdkMessage = Record<string, unknown>;

export type WireEvent = JsonObject & { type: string };

/** How a turn ended, as the `result` line says it. */
export interface Ended {
  status: 'completed' | 'failed' | 'interrupted';
  error?: string;
  apiErrorStatus?: number;
}

export interface Translated {
  events: WireEvent[];
  ended?: Ended;
}

/** The most of a tool's result text a call item carries — the rest is cut. arbitrary. */
export const RESULT_MAX_CHARS = 100_000;

/** The server the adapter's relay is attached under; its tools go up under their own names. */
const RELAY_SERVER = 'relay';

/** The tool Claude asks the person through. It is a `question`, not a `toolCall`. */
export const ASK_TOOL = 'AskUserQuestion';

/** The tool Claude keeps its plan with. It is a `plan`, not a `toolCall`. */
const PLAN_TOOL = 'TodoWrite';

function isObject(v: unknown): v is Record<string, unknown> {
  return v != null && typeof v === 'object' && !Array.isArray(v);
}

function str(v: unknown): string | undefined {
  return typeof v === 'string' && v !== '' ? v : undefined;
}

function num(v: unknown): number | undefined {
  return typeof v === 'number' && Number.isFinite(v) ? v : undefined;
}

/** `mcp__relay__ListTables` → `ListTables`; any other name as it is. */
export function toolName(name: string): string {
  const prefix = `mcp__${RELAY_SERVER}__`;
  return name.startsWith(prefix) ? name.slice(prefix.length) : name;
}

/** A tool result's content (a string, or text blocks) as one text. */
export function resultText(content: unknown): string {
  if (typeof content === 'string') return content;
  if (!Array.isArray(content)) return '';
  return content
    .map((b) => (isObject(b) && b.type === 'text' && typeof b.text === 'string' ? b.text : ''))
    .filter((t) => t !== '')
    .join('\n');
}

const TASK_STATE: Record<string, string> = {
  completed: 'ok',
  failed: 'fail',
  stopped: 'stopped',
  killed: 'stopped',
};

/** The kinds of task that are an agent. */
const AGENT_TASKS = new Set(['local_agent', 'remote_agent', 'in_process_teammate']);

/** A shell command, a Monitor's included. */
const SHELL_TASK = 'local_bash';

/** The tools whose task is a shell command — how a task that does not name its kind is told from an agent. */
const SHELL_TOOLS = new Set(['Bash', 'Monitor']);

interface Task {
  title: string;
  parentId?: string;
  /** Absent: a sub-agent. */
  kind?: 'background';
}

interface OpenCall {
  name: string;
  arguments: JsonObject;
  startedAt: number;
  parentId?: string;
}

/**
 * What the session has used so far per model, sub-agents and compaction included. Claude's totals run on across turns and
 * across a resume, so a reader counts what they grew by.
 */
function modelTotals(modelUsage: unknown): JsonObject[] {
  if (!isObject(modelUsage)) return [];
  const out: JsonObject[] = [];
  for (const [model, u] of Object.entries(modelUsage)) {
    if (!isObject(u)) continue;
    const cached = num(u.cacheReadInputTokens) ?? 0;
    const input = (num(u.inputTokens) ?? 0) + (num(u.cacheCreationInputTokens) ?? 0) + cached;
    const output = num(u.outputTokens) ?? 0;
    if (input + output > 0) out.push({ model, inputTokens: input, cachedInputTokens: cached, outputTokens: output });
  }
  return out;
}

export class Translator {
  private readonly calls = new Map<string, OpenCall>();
  /** The calls that changed the conversation's plan and have no result yet. */
  private readonly planCalls = new Set<string>();
  /** The call that started a task → the task's id: a sub-agent's own calls hang on the task. */
  private readonly taskOfCall = new Map<string, string>();
  private readonly tasks = new Map<string, Task>();
  /** Shell commands a call still waits for: the call says all there is to say, until the command moves to the background. */
  private readonly waitedFor = new Map<string, Task>();
  /** Text items begun by deltas and not yet completed by their message, per message id, in order. */
  private readonly drafts = new Map<string, string[]>();
  /** How many text items a message id has given so far — a second block of one message gets `<id>.1`. */
  private readonly textItems = new Map<string, number>();
  /** The stream's block index → the text item that block writes into. */
  private readonly blockItem = new Map<number, string>();
  private streaming: string | undefined;
  private compactions = 0;

  constructor(
    private readonly turnId: string,
    private readonly now: () => number,
    /** True once the person asked to stop: the turn's `result` then reads as interrupted, whatever it says. */
    private readonly interrupted: () => boolean = () => false,
  ) {}

  message(m: SdkMessage): Translated {
    switch (m.type) {
      case 'stream_event':
        return { events: this.streamEvent(m) };
      case 'assistant':
        return { events: this.assistant(m) };
      case 'user':
        return { events: this.user(m) };
      case 'system':
        return { events: this.system(m) };
      case 'result':
        return this.result(m);
      // Where a message sent with an id stands in Claude's queue; the session reads the echo of the message instead.
      case 'command_lifecycle':
        return { events: [] };
      default:
        return { events: [this.notice(`claude: ${String(m.type)}`)] };
    }
  }

  private notice(text: string): WireEvent {
    return { type: 'notice', turnId: this.turnId, level: 'debug', text };
  }

  private nextTextId(messageId: string): string {
    const n = this.textItems.get(messageId) ?? 0;
    this.textItems.set(messageId, n + 1);
    return n === 0 ? messageId : `${messageId}.${n}`;
  }

  private streamEvent(m: SdkMessage): WireEvent[] {
    if (typeof m.parent_tool_use_id === 'string') return [];
    const e = m.event;
    if (!isObject(e)) return [];
    if (e.type === 'message_start') {
      this.streaming = isObject(e.message) ? str(e.message.id) : undefined;
      this.blockItem.clear();
      return [];
    }
    if (e.type !== 'content_block_delta' || !isObject(e.delta) || e.delta.type !== 'text_delta') return [];
    const text = str(e.delta.text);
    if (text == null || this.streaming == null) return [];
    const index = num(e.index) ?? 0;
    const out: WireEvent[] = [];
    let itemId = this.blockItem.get(index);
    if (itemId == null) {
      itemId = this.nextTextId(this.streaming);
      this.blockItem.set(index, itemId);
      const open = this.drafts.get(this.streaming) ?? [];
      open.push(itemId);
      this.drafts.set(this.streaming, open);
      out.push({ type: 'item.started', turnId: this.turnId, item: { type: 'agentMessage', id: itemId, text: '' } });
    }
    out.push({ type: 'item.delta', turnId: this.turnId, itemId, text });
    return out;
  }

  private assistant(m: SdkMessage): WireEvent[] {
    const message = isObject(m.message) ? m.message : {};
    const content = Array.isArray(message.content) ? message.content : [];
    const parent = typeof m.parent_tool_use_id === 'string' ? m.parent_tool_use_id : undefined;
    const messageId = str(message.id) ?? str(m.uuid) ?? `m${this.textItems.size + 1}`;
    const out: WireEvent[] = [];
    for (const block of content) {
      if (!isObject(block)) continue;
      if (block.type === 'text' && parent == null) {
        const text = typeof block.text === 'string' ? block.text : '';
        if (text.trim() === '') continue;
        const itemId = this.drafts.get(messageId)?.shift() ?? this.begin(messageId, out);
        out.push({ type: 'item.completed', turnId: this.turnId, item: { type: 'agentMessage', id: itemId, text } });
      } else if (block.type === 'tool_use') {
        this.toolUse(block, parent, out);
      }
    }
    return out;
  }

  /** A text item that was never drafted: it starts empty, as a drafted one does, and the caller completes it. */
  private begin(messageId: string, out: WireEvent[]): string {
    const itemId = this.nextTextId(messageId);
    out.push({ type: 'item.started', turnId: this.turnId, item: { type: 'agentMessage', id: itemId, text: '' } });
    return itemId;
  }

  /** The calls the turn itself waits for, not those of its sub-agents. */
  openCalls(): { id: string; name: string }[] {
    return [...this.calls].filter(([, c]) => c.parentId == null).map(([id, c]) => ({ id, name: c.name }));
  }

  private toolUse(block: Record<string, unknown>, parent: string | undefined, out: WireEvent[]): void {
    const id = str(block.id);
    const name = str(block.name);
    if (id == null || name == null) return;
    // The question is shown from the permission request that carries it, once; the call is not a call to show.
    if (name === ASK_TOOL) return;
    if (name === PLAN_TOOL) {
      // A sub-agent's plan is its own, not the conversation's.
      if (parent == null) this.planCalls.add(id);
      return;
    }
    const args = isObject(block.input) ? (block.input as JsonObject) : {};
    const parentId = parent == null ? undefined : (this.taskOfCall.get(parent) ?? parent);
    const startedAt = this.now();
    this.calls.set(id, { name: toolName(name), arguments: args, startedAt, ...(parentId != null ? { parentId } : {}) });
    out.push({
      type: 'item.started',
      turnId: this.turnId,
      item: {
        type: 'toolCall',
        id,
        name: toolName(name),
        arguments: args,
        state: 'running',
        startedAt,
        ...(parentId != null ? { parentId } : {}),
      },
    });
  }

  private user(m: SdkMessage): WireEvent[] {
    const message = isObject(m.message) ? m.message : {};
    const content = Array.isArray(message.content) ? message.content : [];
    const out: WireEvent[] = [];
    for (const block of content) {
      if (!isObject(block) || block.type !== 'tool_result') continue;
      const id = str(block.tool_use_id);
      if (id != null && this.planCalls.delete(id)) {
        if (block.is_error !== true) out.push(...this.plan(m.tool_use_result));
        continue;
      }
      const call = id == null ? undefined : this.calls.get(id);
      if (id == null || call == null) continue;
      this.calls.delete(id);
      const failed = block.is_error === true;
      const full = resultText(block.content);
      out.push({
        type: 'item.completed',
        turnId: this.turnId,
        item: {
          type: 'toolCall',
          id,
          name: call.name,
          arguments: call.arguments,
          state: failed ? 'failed' : 'completed',
          result: full.length > RESULT_MAX_CHARS ? full.slice(0, RESULT_MAX_CHARS) : full,
          startedAt: call.startedAt,
          endedAt: this.now(),
          ...(call.parentId != null ? { parentId: call.parentId } : {}),
        },
      });
    }
    return out;
  }

  /** The plan as Claude Code took it: the call's own arguments may still be in a form it put right. */
  private plan(result: unknown): WireEvent[] {
    const taken = isObject(result) && Array.isArray(result.newTodos) ? result.newTodos.filter(isObject) : [];
    if (taken.length === 0) return [];
    const todos = taken.map((t) => ({ content: str(t.content) ?? '', status: str(t.status) ?? 'pending' }));
    return [{ type: 'item.completed', turnId: this.turnId, item: { type: 'plan', id: 'plan', todos } }];
  }

  private system(m: SdkMessage): WireEvent[] {
    const subtype = str(m.subtype) ?? '';
    if (subtype === 'compact_boundary') {
      const meta = isObject(m.compact_metadata) ? m.compact_metadata : {};
      const before = num(meta.pre_tokens);
      const after = num(meta.post_tokens);
      this.compactions += 1;
      return [
        {
          type: 'item.completed',
          turnId: this.turnId,
          item: {
            type: 'compaction',
            id: `c${this.compactions}`,
            ...(before != null ? { beforeTokens: before } : {}),
            ...(after != null ? { afterTokens: after } : {}),
          },
        },
      ];
    }
    if (subtype === 'task_started') return this.taskStarted(m);
    if (subtype === 'task_notification') return this.taskEnded(str(m.task_id), TASK_STATE[str(m.status) ?? '']);
    if (subtype === 'task_updated') {
      const patch = isObject(m.patch) ? m.patch : {};
      if (patch.is_backgrounded === true) return this.movedToBackground(str(m.task_id));
      return this.taskEnded(str(m.task_id), TASK_STATE[str(patch.status) ?? '']);
    }
    // The session's own bookkeeping (init, status, progress lines) says nothing a person reads.
    return [];
  }

  private taskStarted(m: SdkMessage): WireEvent[] {
    const id = str(m.task_id);
    if (id == null) return [];
    const callId = str(m.tool_use_id);
    // Housekeeping nobody asked for.
    if (m.skip_transcript === true || m.ambient === true) return [];
    const type = str(m.task_type) ?? (SHELL_TOOLS.has(this.calls.get(callId ?? '')?.name ?? '') ? SHELL_TASK : 'local_agent');
    const agent = AGENT_TASKS.has(type);
    const task: Task = {
      title: str(m.description) ?? id,
      ...(callId != null ? { parentId: callId } : {}),
      ...(agent ? {} : { kind: 'background' }),
    };
    // Claude tells of any command that has run for about three seconds, not only of one left in the background.
    if (type === SHELL_TASK && m.is_backgrounded !== true) {
      this.waitedFor.set(id, task);
      return [];
    }
    if (agent && callId != null) this.taskOfCall.set(callId, id);
    return this.taskBegun(id, task);
  }

  private taskBegun(id: string, task: Task): WireEvent[] {
    this.tasks.set(id, task);
    return [{ type: 'item.started', turnId: this.turnId, item: { type: 'task', id, ...task, state: 'run' } }];
  }

  private movedToBackground(id: string | undefined): WireEvent[] {
    const task = id == null ? undefined : this.waitedFor.get(id);
    if (id == null || task == null) return [];
    this.waitedFor.delete(id);
    return this.taskBegun(id, task);
  }

  private taskEnded(id: string | undefined, state: string | undefined): WireEvent[] {
    if (id == null || state == null) return [];
    const task = this.tasks.get(id);
    if (task == null) return [];
    this.tasks.delete(id);
    return [{ type: 'item.completed', turnId: this.turnId, item: { type: 'task', id, ...task, state } }];
  }

  private result(m: SdkMessage): Translated {
    const events: WireEvent[] = [];
    const usage = isObject(m.usage) ? m.usage : {};
    const input =
      (num(usage.input_tokens) ?? 0) + (num(usage.cache_creation_input_tokens) ?? 0) + (num(usage.cache_read_input_tokens) ?? 0);
    const output = num(usage.output_tokens) ?? 0;
    if (input + output > 0) {
      const models = modelTotals(m.modelUsage);
      events.push({
        type: 'usage',
        turnId: this.turnId,
        inputTokens: input,
        outputTokens: output,
        totalTokens: input + output,
        ...(models.length > 0 ? { models } : {}),
      });
    }
    const body = typeof m.result === 'string' ? m.result : '';
    let ended: Ended;
    if (this.interrupted()) {
      ended = { status: 'interrupted' };
    } else if (m.is_error === true || (str(m.subtype) != null && m.subtype !== 'success')) {
      const status = num(m.api_error_status);
      ended = {
        status: 'failed',
        error: body !== '' ? body : `the turn ended with ${String(m.subtype)}`,
        ...(status != null ? { apiErrorStatus: status } : {}),
      };
    } else {
      ended = { status: 'completed' };
    }
    return { events, ended };
  }
}
