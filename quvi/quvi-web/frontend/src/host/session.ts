import { appAddressOf } from './address';
import { AppTools } from './appTools';
import { readAppFile, type AppFile, type SaveOutcome } from './download';
import { readAppLink, type OpenOutcome } from './link';

export type Theme = 'light' | 'dark';

export interface HostContext {
  theme: Theme;
  lang: string;
  tz: string;
  density: 'comfortable' | 'compact';
  width: number;
  /** The console's design tokens, name to value — only to a Tool Screen, whose document keeps them on its root. */
  style?: Record<string, string>;
  /** The built-in roles the person holds, as the console read them when it loaded — only to an app the product ships. */
  roles?: string[];
  /** The in-app address the console's own address holds for this app, already valid; absent: the app opens its first screen. */
  address?: string;
  /** The key that calls the voice (Ctrl+Shift+Space), which the app tells the host of and does nothing with; '' for none. */
  voiceKey?: string;
}

/**
 * What the host tells an app about the person: their built-in roles, to an app the product ships and only once the console
 * has read them; nothing to an app an organization uploaded. An app uses them only to choose what it shows — every call it
 * makes is judged by the tool's server as the person.
 */
export function personContext(app: { shipped?: boolean }, roles: readonly string[] | undefined): Pick<HostContext, 'roles'> {
  // Least exposure: an uploaded app is someone else's code, and who holds an administrator's role is worth knowing to it; the
  // product's apps port web_quvi screens that showed menus and buttons by role, so only they are told.
  return app.shipped === true && roles !== undefined ? { roles: [...roles] } : {};
}

export const PROTOCOL_VERSION = '2026-01-26';
/** App → host: the app's in-app address changed. MCP Apps has no address, so this is quring's own method. */
export const ADDRESS_CHANGED = 'quvi/notifications/address-changed';
/** App → host request: load this app's document anew — a report moved into an app redraws after its refresh. quring's own method too. */
export const RELOAD = 'quvi/reload';
/** App → host: the voice's key, which the host context names, went down or up while the app had the keyboard. quring's own method. */
export const VOICE_KEY = 'quvi/notifications/voice-key';
export const MAX_APP_HEIGHT_PX = 1600;
/** The data surface's tool that runs a Data Endpoint by its id, a write included; an app's manifest may list which ids it may name. */
export const CALL_DATA_ENDPOINT = 'CallDataEndpoint';
/** The data surface's tool that only reads a Data Endpoint. A manifest that declares `CallDataEndpoint` declares it too: a read is part of what that allows. */
export const READ_DATA_ENDPOINT = 'ReadDataEndpoint';

type Id = string | number;
interface RpcRequest {
  jsonrpc: '2.0';
  id: Id;
  method: string;
  params?: unknown;
}
interface RpcNotification {
  jsonrpc: '2.0';
  method: string;
  params?: unknown;
}

export const METHOD_NOT_FOUND = -32601;
export const INVALID_REQUEST = -32600;
export const INVALID_PARAMS = -32602;
export const INTERNAL_ERROR = -32603;
/** MCP Apps' implementation-defined error: the host would not do it (the person declined, or another save is open). */
export const DENIED = -32000;

/** MCP `CallToolResult` as the app receives it. */
export interface CallToolResult {
  content: { type: 'text'; text: string }[];
  structuredContent?: unknown;
  isError: boolean;
}

export function newNonce(): string {
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}

export interface SessionOptions {
  nonce: string;
  /** The iframe's window right now; null once it is gone. */
  frameWindow: () => unknown;
  context: () => HostContext;
  /** The app asked for this height; already kept within [0, MAX_APP_HEIGHT_PX]. */
  onResize: (heightPx: number) => void;
  onStateChange?: (state: SessionState) => void;
  /** What the app's manifest declares it calls: server name → tool names. A tool outside it is refused here. */
  tools?: Readonly<Record<string, readonly string[]>>;
  /**
   * The Data Endpoint ids the manifest lets the app call with `CallDataEndpoint` or `ReadDataEndpoint`; any other id is refused here. Absent or empty:
   * the manifest declares none, and the id is not judged.
   */
  dataEndpoints?: readonly string[];
  /** Runs one declared call for the signed-in person, asking them first when quring says so. Throws when it cannot. */
  callTool?: (server: string, name: string, args: Record<string, unknown>) => Promise<CallToolResult>;
  /**
   * Runs a call of an unsaved page, which has no manifest: `tools` and `dataEndpoints` are not judged here, quring judges the
   * call. Given instead of `callTool`.
   */
  callUndeclared?: (name: string, args: Record<string, unknown>) => Promise<CallToolResult>;
  /** Saves one file the app handed over, asking the person first. Throws when it cannot. */
  saveFile?: (file: AppFile) => Promise<SaveOutcome>;
  /** The types `saveFile` takes, type to extension; absent, an app's. */
  fileTypes?: Readonly<Record<string, string>>;
  /** Opens one web address the app handed over in a new tab, asking the person first. Throws when it cannot. */
  openLink?: (url: string) => Promise<OpenOutcome>;
  /** The app moved to this in-app address; null when what it reported is not a valid one. */
  onAddress?: (address: string | null) => void;
  /** Something here gives the model what the app says of its state; absent, the app is told the host does not take it. */
  keepContext?: boolean;
  onContext?: () => void;
  /** The key that calls the voice went down or up in the app. `left`: the keyboard left the app with the key still down. */
  onVoiceKey?: (down: boolean, left: boolean) => void;
  /** Loads the app's document anew in a new session; absent, the app is answered that the host does not. */
  onReload?: () => void;
}

export type SessionState = 'waiting' | 'connected' | 'closed';

interface PortMessage {
  source: unknown;
  data: unknown;
  ports: readonly MessagePort[];
}

/**
 * One generation of one app document. It takes the app's MessagePort only from the iframe it was made for and only with
 * the nonce it issued, once; after that every message goes over that port. A new document in the iframe is a new
 * generation: this one closes and the old port is dead.
 */
export class AppHostSession {
  private state: SessionState = 'waiting';
  private port: MessagePort | null = null;
  private nonce: string | null;
  private initialized = false;
  private saving = false;
  private opening = false;
  private readonly queue: RpcNotification[] = [];
  /** What the app offers to be called; empty until it has said so and once it is gone. */
  readonly tools = new AppTools((message) => this.reply(message));
  /** What the app last said the model should know of it — one, never a history. */
  modelContext: unknown = null;

  constructor(private readonly options: SessionOptions) {
    this.nonce = options.nonce;
  }

  get current(): SessionState {
    return this.state;
  }

  /** Feed every window 'message' event here. True when it was the app's handshake and was taken. */
  handleWindowMessage(event: PortMessage): boolean {
    if (this.state !== 'waiting' || this.nonce === null) return false;
    if (event.source !== this.options.frameWindow()) return false;
    const data = event.data as { type?: unknown; nonce?: unknown } | null;
    if (!data || typeof data !== 'object' || data.type !== 'qp-port' || data.nonce !== this.nonce) return false;
    if (event.ports.length !== 1) return false;

    this.nonce = null;
    this.port = event.ports[0];
    this.port.onmessage = (e: MessageEvent) => this.handlePortMessage(e.data);
    this.setState('connected');
    return true;
  }

  /** Host → app notifications wait until the app has said it is initialized. */
  notify(method: string, params?: unknown): void {
    if (this.state === 'closed') return;
    const message: RpcNotification = { jsonrpc: '2.0', method, params };
    if (this.initialized) {
      this.port?.postMessage(message);
    } else {
      this.queue.push(message);
    }
  }

  contextChanged(patch: Partial<HostContext>): void {
    this.notify('ui/notifications/host-context-changed', patch);
  }

  /** The iframe loaded another document. */
  documentChanged(): void {
    this.close();
  }

  /** The screen is going away: tell the app, then drop the port. */
  teardown(): void {
    if (this.state === 'connected' && this.initialized) {
      this.port?.postMessage({ jsonrpc: '2.0', id: 'teardown', method: 'ui/resource-teardown', params: {} } satisfies RpcRequest);
    }
    this.close();
  }

  private close(): void {
    if (this.state === 'closed') return;
    if (this.port) {
      this.port.onmessage = null;
      this.port.close();
    }
    this.port = null;
    this.nonce = null;
    this.tools.close();
    this.modelContext = null;
    this.queue.length = 0;
    this.setState('closed');
  }

  private setState(state: SessionState): void {
    this.state = state;
    this.options.onStateChange?.(state);
  }

  private handlePortMessage(data: unknown): void {
    if (!data || typeof data !== 'object') return;
    const message = data as Partial<RpcRequest> & Partial<RpcNotification> & { result?: unknown; error?: { message?: unknown } };
    const hasId = typeof message.id === 'string' || typeof message.id === 'number';
    if (message.jsonrpc === '2.0' && message.method === undefined && hasId && this.tools.answered(message.id, message)) return;
    if (message.jsonrpc !== '2.0' || typeof message.method !== 'string') {
      if (hasId) this.reply({ jsonrpc: '2.0', id: message.id as Id, error: { code: INVALID_REQUEST, message: 'Invalid Request' } });
      return;
    }
    switch (message.method) {
      case 'ui/initialize':
        if (hasId) {
          this.tools.initialize(message.params);
          this.reply({
            jsonrpc: '2.0',
            id: message.id as Id,
            result: {
              protocolVersion: PROTOCOL_VERSION,
              hostInfo: { name: 'quring-web', version: '1' },
              hostCapabilities: {
                ...(this.options.callTool || this.options.callUndeclared ? { serverTools: {} } : {}),
                ...(this.options.saveFile ? { downloadFile: {} } : {}),
                ...(this.options.openLink ? { openLinks: {} } : {}),
                ...(this.options.keepContext ? { updateModelContext: { text: {}, structuredContent: {} } } : {}),
              },
              hostContext: this.options.context(),
            },
          });
        }
        return;
      case 'ui/notifications/initialized':
        if (!hasId && !this.initialized) {
          this.initialized = true;
          for (const queued of this.queue.splice(0)) this.port?.postMessage(queued);
        }
        return;
      case 'ui/notifications/size-changed': {
        const height = (message.params as { height?: unknown } | undefined)?.height;
        if (!hasId && typeof height === 'number' && Number.isFinite(height)) {
          this.options.onResize(Math.min(Math.max(Math.ceil(height), 0), MAX_APP_HEIGHT_PX));
        }
        return;
      }
      case 'notifications/tools/list_changed':
        if (!hasId) this.tools.listChanged();
        return;
      case 'ui/update-model-context':
        if (hasId && !this.options.keepContext) {
          this.reply({ jsonrpc: '2.0', id: message.id as Id, error: { code: METHOD_NOT_FOUND, message: `Method not found: ${message.method}` } });
        } else if (hasId) {
          this.modelContext = message.params ?? null;
          this.reply({ jsonrpc: '2.0', id: message.id as Id, result: {} });
          this.options.onContext?.();
        }
        return;
      case 'tools/call':
        if (hasId) this.callTool(message.id as Id, message.params);
        return;
      case 'ui/download-file':
        if (hasId && this.options.saveFile) {
          this.saveFile(message.id as Id, message.params);
          return;
        }
        if (hasId) this.reply({ jsonrpc: '2.0', id: message.id as Id, error: { code: METHOD_NOT_FOUND, message: `Method not found: ${message.method}` } });
        return;
      case 'ui/open-link':
        if (hasId && this.options.openLink) {
          this.openLink(message.id as Id, message.params);
          return;
        }
        if (hasId) this.reply({ jsonrpc: '2.0', id: message.id as Id, error: { code: METHOD_NOT_FOUND, message: `Method not found: ${message.method}` } });
        return;
      case RELOAD:
        if (hasId && this.options.onReload) {
          // Answered first: the reload ends this session, and the app learns its ask was taken.
          this.reply({ jsonrpc: '2.0', id: message.id as Id, result: {} });
          this.options.onReload();
          return;
        }
        if (hasId) this.reply({ jsonrpc: '2.0', id: message.id as Id, error: { code: METHOD_NOT_FOUND, message: `Method not found: ${message.method}` } });
        return;
      case VOICE_KEY: {
        const told = message.params as { down?: unknown; left?: unknown } | undefined;
        if (!hasId) this.options.onVoiceKey?.(told?.down === true, told?.left === true);
        return;
      }
      case ADDRESS_CHANGED: {
        const address = appAddressOf((message.params as { address?: unknown } | undefined)?.address);
        if (!hasId) this.options.onAddress?.(address);
        return;
      }
      default:
        if (hasId) this.reply({ jsonrpc: '2.0', id: message.id as Id, error: { code: METHOD_NOT_FOUND, message: `Method not found: ${message.method}` } });
    }
  }

  private callTool(id: Id, params: unknown): void {
    const { name, arguments: args } = (params ?? {}) as { name?: unknown; arguments?: unknown };
    if (typeof name !== 'string' || (args !== undefined && (args === null || typeof args !== 'object' || Array.isArray(args)))) {
      this.reply({ jsonrpc: '2.0', id, error: { code: INVALID_PARAMS, message: 'tools/call needs a name and an arguments object' } });
      return;
    }
    if (this.options.callUndeclared) {
      this.answerCall(id, this.options.callUndeclared(name, (args ?? {}) as Record<string, unknown>));
      return;
    }
    const server = this.serverOf(name);
    if (server === null || !this.options.callTool) {
      this.reply({ jsonrpc: '2.0', id, error: { code: INVALID_PARAMS, message: `Tool not declared in this app's manifest: ${name}` } });
      return;
    }
    // Like an undeclared tool, refused here with nothing asked or sent: the app's own code runs in the frame, so the host is the
    // only place this can be judged.
    const wanted = (args as { endpointId?: unknown } | undefined)?.endpointId;
    if ((name === CALL_DATA_ENDPOINT || name === READ_DATA_ENDPOINT) && !this.endpointDeclared(wanted)) {
      this.reply({ jsonrpc: '2.0', id, error: { code: INVALID_PARAMS, message: `Data Endpoint not declared in this app's manifest: ${typeof wanted === 'string' ? wanted : '(none)'}` } });
      return;
    }
    this.answerCall(id, this.options.callTool(server, name, (args ?? {}) as Record<string, unknown>));
  }

  private answerCall(id: Id, call: Promise<CallToolResult>): void {
    // The answer goes to this generation's port only: a document that replaced it never hears it.
    const port = this.port;
    call.then(
      (result) => {
        if (this.port === port) this.reply({ jsonrpc: '2.0', id, result });
      },
      (error: unknown) => {
        if (this.port === port) this.reply({ jsonrpc: '2.0', id, error: { code: INTERNAL_ERROR, message: error instanceof Error ? error.message : 'tools/call failed' } });
      },
    );
  }

  private saveFile(id: Id, params: unknown): void {
    const file = readAppFile(params, this.options.fileTypes);
    if ('refused' in file) {
      this.reply({ jsonrpc: '2.0', id, error: { code: INVALID_PARAMS, message: file.refused } });
      return;
    }
    // One question at a time: an app cannot stack dialogs over the screen faster than the person answers them.
    if (this.saving) {
      this.reply({ jsonrpc: '2.0', id, error: { code: DENIED, message: 'Another file is waiting for the person' } });
      return;
    }
    this.saving = true;
    const port = this.port;
    this.options.saveFile!(file).then(
      (outcome) => {
        this.saving = false;
        if (this.port !== port) return;
        if (outcome === 'saved') this.reply({ jsonrpc: '2.0', id, result: {} });
        else this.reply({ jsonrpc: '2.0', id, error: { code: DENIED, message: 'Download denied by user' } });
      },
      (error: unknown) => {
        this.saving = false;
        if (this.port === port) this.reply({ jsonrpc: '2.0', id, error: { code: INTERNAL_ERROR, message: error instanceof Error ? error.message : 'ui/download-file failed' } });
      },
    );
  }

  private openLink(id: Id, params: unknown): void {
    const link = readAppLink(params);
    if ('refused' in link) {
      this.reply({ jsonrpc: '2.0', id, error: { code: INVALID_PARAMS, message: link.refused } });
      return;
    }
    // One question at a time, like a file: an app cannot stack dialogs over the screen faster than the person answers them.
    if (this.opening) {
      this.reply({ jsonrpc: '2.0', id, error: { code: DENIED, message: 'Another link is waiting for the person' } });
      return;
    }
    this.opening = true;
    const port = this.port;
    this.options.openLink!(link.url).then(
      (outcome) => {
        this.opening = false;
        if (this.port !== port) return;
        if (outcome === 'opened') this.reply({ jsonrpc: '2.0', id, result: {} });
        else this.reply({ jsonrpc: '2.0', id, error: { code: DENIED, message: 'Open link denied by user' } });
      },
      (error: unknown) => {
        this.opening = false;
        if (this.port === port) this.reply({ jsonrpc: '2.0', id, error: { code: INTERNAL_ERROR, message: error instanceof Error ? error.message : 'ui/open-link failed' } });
      },
    );
  }

  private endpointDeclared(endpointId: unknown): boolean {
    const declared = this.options.dataEndpoints ?? [];
    return declared.length === 0 || (typeof endpointId === 'string' && declared.includes(endpointId));
  }

  private serverOf(tool: string): string | null {
    const declared = Object.entries(this.options.tools ?? {});
    for (const [server, names] of declared) {
      if (names.includes(tool)) return server;
    }
    // A manifest written before ReadDataEndpoint existed declares CallDataEndpoint only; the read goes to that server.
    if (tool === READ_DATA_ENDPOINT) {
      for (const [server, names] of declared) {
        if (names.includes(CALL_DATA_ENDPOINT)) return server;
      }
    }
    return null;
  }

  private reply(message: unknown): void {
    this.port?.postMessage(message);
  }
}
