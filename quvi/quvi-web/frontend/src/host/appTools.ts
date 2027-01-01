import type { CallToolResult } from './session';

// The tools an app offers while it is open — MCP Apps' app-provided tools (still a draft of the standard, so only this file and
// the page's own host file know its shape). The host asks over the same port the app asks it on; both number their own requests.

export interface AppTool {
  name: string;
  description: string;
  inputSchema: Record<string, unknown>;
  /** The app can be gone through by calling this tool with each step's arguments in turn. */
  walk?: AppWalk;
}

export interface AppWalk {
  /** What the button that starts it is called. */
  label: string;
  steps: { title: string; args: Record<string, unknown> }[];
}

export type AppToolFailure = 'unknown-tool' | 'bad-arguments' | 'tool-failed' | 'timeout';

/** Why an app's tool did not run or did not finish; `message` is the app's own words, empty when the host refused. */
export class AppToolError extends Error {
  constructor(readonly reason: AppToolFailure, message = '') {
    super(message);
  }
}

// The standard recommends no more than this many.
const MAX_TOOLS = 50;
const MAX_STEPS = 100;
const MAX_LABEL = 40;
const NAME = /^[A-Za-z0-9_.-]{1,64}$/;

type Answer = { result?: unknown; error?: { message?: unknown } };

export class AppTools {
  private offered = false;
  private toldOfChanges = false;
  private known: AppTool[] | null = null;
  private nextId = 1;
  private readonly offeredHere = new Map<string, { tool: AppTool; run: (args: Record<string, unknown>) => Promise<CallToolResult> }>();
  /** Called when the app may offer something else than before. */
  onChange: (() => void) | null = null;
  private readonly waiting = new Map<string, (answer: Answer | null) => void>();

  constructor(private readonly post: (message: unknown) => void) {}

  /** A tool of the console's own for this page, beside the page's. One of the page's under the same name is not reached. */
  offer(tool: AppTool, run: (args: Record<string, unknown>) => Promise<CallToolResult>): void {
    this.offeredHere.set(tool.name, { tool, run });
    this.onChange?.();
  }

  /** The params of the app's `ui/initialize`. */
  initialize(params: unknown): void {
    const tools = (params as { appCapabilities?: { tools?: { listChanged?: unknown } } } | undefined)?.appCapabilities?.tools;
    this.offered = !!tools && typeof tools === 'object';
    this.toldOfChanges = tools?.listChanged === true;
    this.known = null;
    this.onChange?.();
  }

  listChanged(): void {
    this.known = null;
    this.onChange?.();
  }

  /** The app answered one of the host's requests. False: the host has no such request open. */
  answered(id: unknown, answer: Answer): boolean {
    const take = this.waiting.get(String(id));
    if (!take) return false;
    this.waiting.delete(String(id));
    take(answer);
    return true;
  }

  /** What can be called on the page now: what the app offers, none when it does not say in time, and what the console does. */
  async list(ms: number): Promise<AppTool[]> {
    const apps = await this.listApps(ms);
    if (this.offeredHere.size === 0) return apps;
    return [...apps.filter((tool) => !this.offeredHere.has(tool.name)), ...[...this.offeredHere.values()].map(({ tool }) => tool)];
  }

  private async listApps(ms: number): Promise<AppTool[]> {
    if (!this.offered) return [];
    if (this.known) return this.known;
    const answer = await this.ask('tools/list', {}, ms);
    const tools = readTools((answer?.result as { tools?: unknown } | undefined)?.tools);
    // An app that never tells of a change is asked each time.
    if (answer?.result && this.toldOfChanges) this.known = tools;
    return tools;
  }

  /** Runs one tool the app offers now. Throws {@link AppToolError}. */
  async call(name: string, args: Record<string, unknown>, ms: number): Promise<CallToolResult> {
    const until = Date.now() + ms;
    const tool = (await this.list(ms)).find((t) => t.name === name);
    if (!tool) throw new AppToolError('unknown-tool');
    if (!fits(tool.inputSchema, args)) throw new AppToolError('bad-arguments');
    const here = this.offeredHere.get(name);
    if (here) return here.run(args);
    const answer = await this.ask('tools/call', { name, arguments: args }, Math.max(0, until - Date.now()));
    if (answer === null) throw new AppToolError('timeout');
    if (answer.error) throw new AppToolError('tool-failed', typeof answer.error.message === 'string' ? answer.error.message : '');
    const result = (answer.result ?? {}) as Partial<CallToolResult>;
    return { content: Array.isArray(result.content) ? result.content : [], structuredContent: result.structuredContent, isError: result.isError === true };
  }

  /** The app is gone: its tools go with it, and nobody waits for it. */
  close(): void {
    this.offeredHere.clear();
    this.offered = false;
    this.known = null;
    for (const take of this.waiting.values()) take(null);
    this.waiting.clear();
  }

  private ask(method: string, params: unknown, ms: number): Promise<Answer | null> {
    const id = `host-${this.nextId++}`;
    return new Promise((resolve) => {
      const timer = setTimeout(() => {
        this.waiting.delete(id);
        resolve(null);
      }, ms);
      this.waiting.set(id, (answer) => {
        clearTimeout(timer);
        resolve(answer);
      });
      this.post({ jsonrpc: '2.0', id, method, params });
    });
  }
}

function readTools(raw: unknown): AppTool[] {
  const tools: AppTool[] = [];
  for (const t of Array.isArray(raw) ? raw : []) {
    const { name, description, inputSchema, _meta } = (t ?? {}) as Record<string, unknown>;
    if (typeof name !== 'string' || !NAME.test(name) || tools.some((known) => known.name === name)) continue;
    const walk = readWalk((_meta as Record<string, unknown> | undefined)?.['quvi/walk']);
    tools.push({
      name,
      description: typeof description === 'string' ? description : '',
      inputSchema: inputSchema && typeof inputSchema === 'object' && !Array.isArray(inputSchema) ? inputSchema as Record<string, unknown> : {},
      ...(walk && { walk }),
    });
    if (tools.length === MAX_TOOLS) break;
  }
  return tools;
}

function readWalk(raw: unknown): AppWalk | null {
  const { label, steps } = (raw ?? {}) as Record<string, unknown>;
  if (typeof label !== 'string' || !label.trim() || !Array.isArray(steps)) return null;
  const read = steps.slice(0, MAX_STEPS).flatMap((s) => {
    const { title, args } = (s ?? {}) as Record<string, unknown>;
    return typeof title === 'string' && title && args && typeof args === 'object' && !Array.isArray(args) ? [{ title, args: args as Record<string, unknown> }] : [];
  });
  return read.length > 0 ? { label: label.trim().slice(0, MAX_LABEL), steps: read } : null;
}

const TYPES: Record<string, (v: unknown) => boolean> = {
  string: (v) => typeof v === 'string',
  number: (v) => typeof v === 'number',
  integer: (v) => Number.isInteger(v),
  boolean: (v) => typeof v === 'boolean',
  array: Array.isArray,
  object: (v) => v !== null && typeof v === 'object' && !Array.isArray(v),
  null: (v) => v === null,
};

// The first level only: what is missing, of another kind, or not among the choices. The app's own function judges the rest.
function fits(schema: Record<string, unknown>, args: Record<string, unknown>): boolean {
  const properties = (schema.properties ?? {}) as Record<string, { type?: unknown; enum?: unknown } | undefined>;
  if (Array.isArray(schema.required) && schema.required.some((name) => !Object.hasOwn(args, String(name)))) return false;
  return Object.entries(args).every(([name, value]) => {
    const wanted = Object.hasOwn(properties, name) ? properties[name] : undefined;
    if (!wanted) return schema.additionalProperties !== false;
    const types = (Array.isArray(wanted.type) ? wanted.type : [wanted.type]).map((t) => TYPES[String(t)]).filter(Boolean);
    return (types.length === 0 || types.some((is) => is(value))) && (!Array.isArray(wanted.enum) || wanted.enum.includes(value as never));
  });
}
