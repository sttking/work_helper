import { authFetch } from '../auth/token';

/** The screen's address — the desktop app's tray and its approval window open this page by name. */
export const SERVERS_PATH = '/servers';

/** One person by account id and, when quring knows it, name. */
export interface ServerPerson {
  userId: string;
  name: string | null;
}

/** Who may use a customer domain: every domain manager, always, and the people a domain manager added. */
export interface DomainUsers {
  always: ServerPerson[];
  /** `gone` — the account can no longer sign in and uses nothing. */
  added: (ServerPerson & { gone: boolean })[];
  /** The reader is a domain manager, who adds and removes. */
  canEdit: boolean;
}

/** A kept account as a domain manager is shown it — user names and which kind of secret, never a secret. */
export interface AccountSummary {
  username: string;
  auth: 'password' | 'key';
  jumpUsername: string | null;
  jumpAuth: 'password' | 'key' | null;
  /** A sudo password is kept. */
  sudo: boolean;
  updatedBy: string | null;
  updatedAt: string | null;
}

/**
 * A customer domain as its settings file says — read only on the screen. `targetHost`, `jumpHost`: `host[:port]`. The kept
 * account fields are a `password` domain's: `account` (the people's shared account) only to a domain manager, the rest to
 * everyone who sees the domain.
 */
export interface CustomerServer {
  name: string;
  auth: 'password' | 'key';
  targetHost: string;
  targetDir: string;
  jumpHost: string | null;
  agentAllowed: boolean;
  users: DomainUsers;
  hasAccount: boolean;
  account: AccountSummary | null;
  agentAccount: { username: string; auth: 'password' | 'key' } | null;
  hostKeyPinned: boolean;
  /** The domain's always-ask patterns, oldest first. */
  alwaysAsk: string[];
}

/** One of the reader's hosts. `route` is the reader's own (`vpn` · `jump` · `customer_vpn`), null when they reach none. */
export interface ServerRow {
  host: string;
  kind: 'internal' | 'customer';
  route: string | null;
  tier: number | null;
  customer: CustomerServer | null;
}

export interface ServersView {
  reachAvailable: boolean;
  generatedAt: string | null;
  canManageDomains: boolean;
  canManageBoxes: boolean;
  rows: ServerRow[];
  /** Every account a domain manager may add — empty for anyone else. */
  candidates: ServerPerson[];
  /** The base rules' read-only list, by command name — a reading aid, never a judgement. */
  readOnlyCommands: string[];
}

/** `why`: `no-account` · `box-off` · `person-off`, null when the box can be given to the agent now. */
export interface BoxRow {
  host: string;
  tier: number | null;
  account: string | null;
  usable: boolean;
  why: string | null;
  enabled: boolean;
  /** The box's always-ask patterns, oldest first. */
  alwaysAsk: string[];
}

export interface PersonSwitch {
  userId: string;
  name: string | null;
  enabled: boolean;
  updatedBy: string | null;
  updatedAt: string | null;
}

/** `people` is a box manager's only; `mine` is the reader's own switch. */
export interface BoxesView {
  canManage: boolean;
  available: boolean;
  mine: boolean;
  boxes: BoxRow[];
  people: PersonSwitch[];
}

/** A write the server refused: `reason` is one of RD-C6's codes, or `forbidden` for a 403. */
export class ServersRefused extends Error {
  constructor(readonly reason: string) {
    super(reason);
  }
}

async function read<T>(path: string): Promise<T> {
  const res = await authFetch(path);
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return (await res.json()) as T;
}

async function write<T>(path: string, body: unknown): Promise<T> {
  const res = await authFetch(path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
  const answer = (await res.json().catch(() => ({}))) as { ok?: unknown; reason?: unknown };
  if (res.status === 400 || res.status === 403) {
    throw new ServersRefused(res.status === 403 ? 'forbidden' : typeof answer.reason === 'string' ? answer.reason : '');
  }
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return answer as T;
}

export const getServers = () => read<ServersView>('/api/servers');

export const getBoxes = () => read<BoxesView>('/api/servers/boxes');

/** Whether the rail shows 서버 — the reader has a host there, or manages domains or boxes. */
export async function serversShown(): Promise<boolean> {
  const res = await authFetch('/api/servers/presence');
  if (!res.ok) return false;
  const body = (await res.json().catch(() => ({}))) as { shown?: unknown };
  return body.shown === true;
}

const domainPath = (name: string) => `/api/servers/domains/${encodeURIComponent(name)}/users`;

export async function addDomainUser(domain: string, userId: string): Promise<DomainUsers> {
  return (await write<{ users: DomainUsers }>(domainPath(domain), { userId })).users;
}

export async function removeDomainUser(domain: string, userId: string): Promise<DomainUsers> {
  return (await write<{ users: DomainUsers }>(`${domainPath(domain)}/${encodeURIComponent(userId)}/delete`, {})).users;
}

/** One leg of a kept account: a user name and exactly one of a password or a private key (with its passphrase). */
export interface AccountLeg {
  username: string;
  password?: string;
  privateKey?: string;
  passphrase?: string;
}

/** What a domain manager sends to keep an account. `jump` when the domain names a jump host; no `sudoPassword` — sudo is not answered. */
export interface AccountInput extends AccountLeg {
  jump: AccountLeg | null;
  sudoPassword?: string;
}

export type AccountKind = 'shared' | 'agent';

const accountPath = (domain: string, kind: AccountKind) =>
  `/api/servers/domains/${encodeURIComponent(domain)}/${kind === 'shared' ? 'account' : 'agent-account'}`;

export async function setAccount(domain: string, kind: AccountKind, input: AccountInput): Promise<CustomerServer> {
  return (await write<{ domain: CustomerServer }>(accountPath(domain, kind), input)).domain;
}

export async function removeAccount(domain: string, kind: AccountKind): Promise<CustomerServer> {
  return (await write<{ domain: CustomerServer }>(`${accountPath(domain, kind)}/delete`, {})).domain;
}

export async function forgetHostKeys(domain: string): Promise<CustomerServer> {
  return (await write<{ domain: CustomerServer }>(`/api/servers/domains/${encodeURIComponent(domain)}/hostkey/delete`, {})).domain;
}

const domainPatterns = (domain: string) => `/api/servers/domains/${encodeURIComponent(domain)}/always-ask`;
const boxPatterns = (host: string) => `/api/servers/boxes/${encodeURIComponent(host)}/always-ask`;

export async function addDomainPattern(domain: string, pattern: string): Promise<string[]> {
  return (await write<{ alwaysAsk: string[] }>(domainPatterns(domain), { pattern })).alwaysAsk;
}

export async function removeDomainPattern(domain: string, pattern: string): Promise<string[]> {
  return (await write<{ alwaysAsk: string[] }>(`${domainPatterns(domain)}/delete`, { pattern })).alwaysAsk;
}

export const addBoxPattern = (host: string, pattern: string) => write<BoxesView>(boxPatterns(host), { pattern });

export const removeBoxPattern = (host: string, pattern: string) => write<BoxesView>(`${boxPatterns(host)}/delete`, { pattern });

export const setBoxSwitch = (host: string, enabled: boolean) =>
  write<BoxesView>(`/api/servers/boxes/${encodeURIComponent(host)}/switch`, { enabled });

export const setPersonSwitch = (userId: string, enabled: boolean) =>
  write<BoxesView>(`/api/servers/people/${encodeURIComponent(userId)}/switch`, { enabled });

// ---------------------------------------------------------------- the desktop app's work space

/**
 * The console's colour tokens the app's work space draws with — the page sends their values, nothing else. A copy of
 * `WORKSPACE_TOKENS` in quvi-desktop's `contracts/src/native.ts` (this build cannot read that directory);
 * `servers/bridge.test.ts` holds the two equal.
 */
export const WORKSPACE_TOKENS = [
  '--fill-ground',
  '--fill-surface',
  '--fill-surface-alt',
  '--fill-brand',
  '--fill-brand-weak',
  '--text-primary',
  '--text-secondary',
  '--text-tertiary',
  '--text-quaternary',
  '--text-on-brand',
  '--text-danger',
  '--text-warning',
  '--text-success',
  '--border-line',
] as const;

export interface WorkspaceStyle {
  scheme: 'light' | 'dark';
  tokens: Record<string, string>;
}

/**
 * 서버's work space as the app's preload puts it on `window.quringNative.serverSpace`: the app draws its own page over the
 * rectangle given (`show`, CSS pixels), takes it down (`hide`), brings a host's tab forward (`open`, by name) and paints
 * with the console's theme (`style`). Nothing comes back — never an address, a key or a byte of a session.
 */
export interface ServerSpace {
  show(rect: { x: number; y: number; width: number; height: number }): void;
  hide(): void;
  open(host: string): void;
  style(s: WorkspaceStyle): void;
}

/** The work space of the desktop app this page runs in; null in a plain browser or an app from before it. */
export function serverSpace(): ServerSpace | null {
  const bridge = (window as { quringNative?: { serverSpace?: ServerSpace } }).quringNative;
  return bridge?.serverSpace ?? null;
}
