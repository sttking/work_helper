import { readAppLink, type OpenOutcome } from './link';
import { DENIED, INTERNAL_ERROR, INVALID_PARAMS, INVALID_REQUEST, MAX_APP_HEIGHT_PX, METHOD_NOT_FOUND, PROTOCOL_VERSION,
  type CallToolResult, type HostContext } from './session';

// A tool's screen is a page someone else wrote, drawn in an iframe with no origin of its own. The policy leaves it no network and no
// outside resource — what it shows comes in over the one message channel the host holds, and the page's only way out is that channel.
export const FRAME_CSP = [
  "default-src 'none'",
  "script-src 'unsafe-inline'",
  "style-src 'unsafe-inline'",
  'img-src data:',
  'font-src data:',
  "connect-src 'none'",
  "frame-src 'none'",
  "object-src 'none'",
  "form-action 'none'",
  "base-uri 'none'",
].join('; ');

export const FRAME_SANDBOX = 'allow-scripts';

/**
 * The document the iframe loads. The policy comes first, ahead of everything the screen wrote — a comment or a second doctype in
 * its text cannot move it behind the screen's own script.
 */
export function frameDocument(html: string): string {
  return `<!DOCTYPE html><meta http-equiv="Content-Security-Policy" content="${FRAME_CSP}">${html}`;
}

type Id = string | number;

interface Message {
  jsonrpc?: unknown;
  id?: unknown;
  method?: unknown;
  params?: unknown;
}

interface Posting {
  postMessage(message: unknown, targetOrigin: string): void;
}

export interface ToolFrameOptions {
  /** The iframe's window right now; null once it is gone. */
  frameWindow: () => unknown;
  context: () => HostContext;
  /** The screen asked for this height; already kept within [0, MAX_APP_HEIGHT_PX]. */
  onResize: (heightPx: number) => void;
  /** Runs one call the screen made, as the signed-in person. Throws when it cannot. Absent: the screen calls no tool. */
  callTool?: (name: string, args: Record<string, unknown>) => Promise<CallToolResult>;
  /** Handed to the screen once it says it is initialized: the arguments of the call whose result it draws. */
  toolInput?: Record<string, unknown>;
  /** Opens one web address the screen handed over in a new tab, asking the person first. Absent: the screen opens none. */
  openLink?: (url: string) => Promise<OpenOutcome>;
  /** The screen has said it is initialized. */
  onReady?: () => void;
  /** Notifications of quring's own that the screen's document sends, by method. */
  onOwn?: Readonly<Record<string, () => void>>;
}

/**
 * The host of one tool screen. It answers only the window it made the iframe for; every call the screen makes goes to the
 * person's own call path, which refuses what the data server did not mark for a screen. The screen never holds a token.
 */
export class ToolFrameHost {
  private initialized = false;
  private closed = false;
  private opening = false;
  private readonly queue: Message[] = [];

  constructor(private readonly options: ToolFrameOptions) {}

  /** Feed every window 'message' event here. True when it came from this screen's window. */
  handleWindowMessage(event: { source: unknown; data: unknown }): boolean {
    if (this.closed || event.source === null || event.source !== this.options.frameWindow()) return false;
    this.handle(event.data);
    return true;
  }

  /** What the screen draws: queued until it has said it is initialized, then sent as it comes. */
  showResult(result: CallToolResult): void {
    this.notify('ui/notifications/tool-result', result);
  }

  contextChanged(patch: Partial<HostContext>): void {
    this.notify('ui/notifications/host-context-changed', patch);
  }

  teardown(): void {
    if (this.initialized && !this.closed) {
      this.post({ jsonrpc: '2.0', id: 'teardown', method: 'ui/resource-teardown', params: {} });
    }
    this.closed = true;
    this.queue.length = 0;
  }

  private notify(method: string, params?: unknown): void {
    if (this.closed) return;
    const message = { jsonrpc: '2.0', method, params };
    if (this.initialized) this.post(message);
    else this.queue.push(message);
  }

  private handle(data: unknown): void {
    if (!data || typeof data !== 'object') return;
    const message = data as Message;
    const hasId = typeof message.id === 'string' || typeof message.id === 'number';
    if (message.jsonrpc !== '2.0' || typeof message.method !== 'string') {
      if (hasId) this.fail(message.id as Id, INVALID_REQUEST, 'Invalid Request');
      return;
    }
    switch (message.method) {
      case 'ui/initialize':
        if (hasId) {
          this.reply(message.id as Id, {
            protocolVersion: PROTOCOL_VERSION,
            hostInfo: { name: 'quring-web', version: '1' },
            hostCapabilities: { ...(this.options.callTool ? { serverTools: {} } : {}), ...(this.options.openLink ? { openLinks: {} } : {}) },
            hostContext: this.options.context(),
          });
        }
        return;
      case 'ui/notifications/initialized':
        if (!hasId && !this.initialized) {
          this.initialized = true;
          if (this.options.toolInput) this.post({ jsonrpc: '2.0', method: 'ui/notifications/tool-input', params: { arguments: this.options.toolInput } });
          for (const queued of this.queue.splice(0)) this.post(queued);
          this.options.onReady?.();
        }
        return;
      case 'ui/notifications/size-changed': {
        const height = (message.params as { height?: unknown } | undefined)?.height;
        if (!hasId && typeof height === 'number' && Number.isFinite(height)) {
          this.options.onResize(Math.min(Math.max(Math.ceil(height), 0), MAX_APP_HEIGHT_PX));
        }
        return;
      }
      case 'tools/call':
        if (hasId && this.options.callTool) this.callTool(message.id as Id, message.params, this.options.callTool);
        else if (hasId) this.fail(message.id as Id, METHOD_NOT_FOUND, `Method not found: ${message.method}`);
        return;
      case 'ui/open-link':
        if (hasId && this.options.openLink) this.openLink(message.id as Id, message.params, this.options.openLink);
        else if (hasId) this.fail(message.id as Id, METHOD_NOT_FOUND, `Method not found: ${message.method}`);
        return;
      case 'ping':
        if (hasId) this.reply(message.id as Id, {});
        return;
      default:
        // Anything else the standard lets a screen ask — sending a message, saving a file — is not given here.
        if (!hasId && Object.hasOwn(this.options.onOwn ?? {}, message.method)) this.options.onOwn![message.method]();
        else if (hasId) this.fail(message.id as Id, METHOD_NOT_FOUND, `Method not found: ${message.method}`);
    }
  }

  private callTool(id: Id, params: unknown, run: NonNullable<ToolFrameOptions['callTool']>): void {
    const { name, arguments: args } = (params ?? {}) as { name?: unknown; arguments?: unknown };
    if (typeof name !== 'string' || name === '' || (args !== undefined && (args === null || typeof args !== 'object' || Array.isArray(args)))) {
      this.fail(id, INVALID_PARAMS, 'tools/call needs a name and an arguments object');
      return;
    }
    run(name, (args ?? {}) as Record<string, unknown>).then(
      (result) => this.reply(id, result),
      (error: unknown) => this.fail(id, error instanceof DeniedCall ? DENIED : INTERNAL_ERROR,
        error instanceof Error ? error.message : 'tools/call failed'),
    );
  }

  private openLink(id: Id, params: unknown, open: NonNullable<ToolFrameOptions['openLink']>): void {
    const link = readAppLink(params);
    if ('refused' in link) {
      this.fail(id, INVALID_PARAMS, link.refused);
      return;
    }
    // One question at a time: a screen cannot stack dialogs faster than the person answers them.
    if (this.opening) {
      this.fail(id, DENIED, 'Another link is waiting for the person');
      return;
    }
    this.opening = true;
    open(link.url).then(
      (outcome) => {
        this.opening = false;
        if (outcome === 'opened') this.reply(id, {});
        else this.fail(id, DENIED, 'Open link denied by user');
      },
      (error: unknown) => {
        this.opening = false;
        this.fail(id, INTERNAL_ERROR, error instanceof Error ? error.message : 'ui/open-link failed');
      },
    );
  }

  private reply(id: Id, result: unknown): void {
    this.post({ jsonrpc: '2.0', id, result });
  }

  private fail(id: Id, code: number, message: string): void {
    this.post({ jsonrpc: '2.0', id, error: { code, message } });
  }

  // The screen has no origin, so only the window it lives in can be addressed — which is the one this host made.
  private post(message: unknown): void {
    if (this.closed) return;
    const target = this.options.frameWindow() as Posting | null;
    target?.postMessage(message, '*');
  }
}

/** A call the person did not approve: the screen hears MCP Apps' "denied" instead of a failure. */
export class DeniedCall extends Error {}
