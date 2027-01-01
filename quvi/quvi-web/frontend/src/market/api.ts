import { authFetch } from '../auth/token';

/**
 * The market (`/api/market/**`): Apps and Skills anyone puts up, reaching only the people who pick them. Ids are decimal
 * strings, times epoch milliseconds, revisions numbers from 1. A refusal carries the agent's `market.*` code; the screen picks
 * the words.
 */
export class MarketError extends Error {
  constructor(readonly code: string, readonly status: number, message: string) {
    super(message);
  }
}

export type Kind = 'APP' | 'SKILL';

export interface Person {
  id: string;
  name?: string;
  /** The account can no longer sign in. */
  left?: boolean;
}

export interface Revision {
  number: number;
  savedBy?: string;
  savedAt?: number;
  note?: string;
  /** An app's bundle. */
  bundleHash?: string;
  /** The name an app's manifest gives. */
  title?: string;
  /** The icon an app's manifest gives — left out of a revision list. */
  icon?: string;
  /** A Skill's application condition. */
  description?: string;
  /** A Skill's body — left out of a revision list. */
  body?: string;
  /** The proposal it took. */
  proposal?: number;
}

export interface Pick {
  alias: string;
  follows: boolean;
  carried: number;
  hidden: boolean;
}

export interface Use {
  person: Person;
  count: number;
  lastUsedAt?: number;
}

export interface Item {
  id: string;
  kind: Kind;
  name: string;
  requirements?: string;
  maintainer: Person;
  offeredTo?: Person;
  latest: Revision;
  picks: number;
  openProposals: number;
  mine?: Pick;
  uses: Use[];
  createdAt?: number;
}

export interface OwnSkill {
  id: string;
  name: string;
}

export interface Overview {
  items: Item[];
  adminOf: Kind[];
  skillsOpen: boolean;
  ownSkills: OwnSkill[];
}

export type ProposalState = 'OPEN' | 'TAKEN' | 'DECLINED' | 'WITHDRAWN';

export interface Proposal {
  number: number;
  author: Person;
  base: number;
  note?: string;
  state: ProposalState;
  createdAt?: number;
  decidedBy?: string;
  decidedAt?: number;
  takenRevision?: number;
  bundleHash?: string;
  title?: string;
  description?: string;
  body?: string;
}

/** The body an app is put up or saved with — `app-input` without `needs`; its `id` is the market name. */
export interface AppBody {
  id: string;
  name: string;
  icon?: string;
  rail?: string;
  starters?: string[];
  tools?: Record<string, string[]>;
  files: Record<string, string>;
}

/** An app's content or a Skill's: one of the two halves. */
export interface Content {
  app?: AppBody;
  description?: string;
  body?: string;
}

async function read<T>(res: Response): Promise<T> {
  if (!res.ok) {
    let code = 'market.failed';
    let message = `HTTP ${res.status}`;
    try {
      const body = (await res.json()) as { code?: unknown; message?: unknown };
      if (typeof body.code === 'string') code = body.code;
      if (typeof body.message === 'string') message = body.message;
    } catch {
      // not JSON — the status says enough
    }
    throw new MarketError(code, res.status, message);
  }
  return (await res.json()) as T;
}

function post(path: string, body: unknown = {}): Promise<Response> {
  return authFetch(path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
}

const at = (id: string) => `/api/market/${encodeURIComponent(id)}`;

export async function overview(): Promise<Overview> {
  const o = await read<Partial<Overview>>(await authFetch('/api/market'));
  return {
    items: Array.isArray(o.items) ? o.items : [],
    adminOf: Array.isArray(o.adminOf) ? o.adminOf : [],
    skillsOpen: o.skillsOpen === true,
    ownSkills: Array.isArray(o.ownSkills) ? o.ownSkills : [],
  };
}

export async function revisions(id: string): Promise<Revision[]> {
  return (await read<{ items?: Revision[] }>(await authFetch(`${at(id)}/revisions`))).items ?? [];
}

export async function proposals(id: string): Promise<Proposal[]> {
  return (await read<{ items?: Proposal[] }>(await authFetch(`${at(id)}/proposals`))).items ?? [];
}

export async function putUpApp(app: AppBody, requirements: string): Promise<Item> {
  return read<Item>(await post('/api/market/apps', { app, requirements }));
}

/** One of the person's own apps as it is now; the app itself stays theirs. */
export async function putUpOwnApp(appId: string, requirements: string): Promise<Item> {
  return read<Item>(await post('/api/market/apps', { appId, requirements }));
}

export async function putUpSkill(itemId: string, requirements: string): Promise<Item> {
  return read<Item>(await post('/api/market/skills', { itemId, requirements }));
}

/** `revision`: the one the person was shown. */
export async function pick(id: string, revision: number, alias?: string): Promise<Item> {
  return read<Item>(await post(`${at(id)}/pick`, alias ? { alias, revision } : { revision }));
}

export async function unpick(id: string): Promise<Item> {
  return read<Item>(await post(`${at(id)}/pick/delete`));
}

export async function moveOn(id: string, revision: number): Promise<Item> {
  return read<Item>(await post(`${at(id)}/pick/move`, { revision }));
}

export async function follow(id: string, on: boolean): Promise<Item> {
  return read<Item>(await post(`${at(id)}/pick/follow`, { on }));
}

/** `base`: the revision the edit started from. */
export async function save(id: string, base: number, note: string, content: Content): Promise<Item> {
  return read<Item>(await post(`${at(id)}/revisions`, { base, note, ...content }));
}

export async function revert(id: string, base: number, revision: number): Promise<Item> {
  return read<Item>(await post(`${at(id)}/revert`, { base, revision }));
}

export async function editRequirements(id: string, requirements: string): Promise<Item> {
  return read<Item>(await post(`${at(id)}/requirements`, { requirements }));
}

export async function takeDown(id: string): Promise<void> {
  const res = await post(`${at(id)}/delete`);
  if (!res.ok) await read(res);
}

export async function propose(id: string, base: number, note: string, content: Content): Promise<Proposal> {
  return read<Proposal>(await post(`${at(id)}/proposals`, { base, note, ...content }));
}

export async function take(id: string, number: number): Promise<Item> {
  return read<Item>(await post(`${at(id)}/proposals/${number}/take`));
}

export async function decline(id: string, number: number): Promise<Proposal> {
  return read<Proposal>(await post(`${at(id)}/proposals/${number}/decline`));
}

export async function withdraw(id: string, number: number): Promise<Proposal> {
  return read<Proposal>(await post(`${at(id)}/proposals/${number}/withdraw`));
}

/** `to` absent takes the standing offer back. */
export async function handOver(id: string, to?: string): Promise<Item> {
  return read<Item>(await post(`${at(id)}/handover`, to ? { to } : {}));
}

export async function answer(id: string, accept: boolean): Promise<Item> {
  return read<Item>(await post(`${at(id)}/handover/answer`, { accept }));
}

export async function setMaintainer(id: string, to: string): Promise<Item> {
  return read<Item>(await post(`${at(id)}/maintainer`, { to }));
}

/**
 * An app folder as the person picked it → the body it is put up with. `manifest.json` gives the name and the rest of the
 * label; the other files are the bundle, their paths relative to the folder. A `needs` is refused here as the server would.
 */
export async function appFromFolder(files: File[]): Promise<AppBody> {
  const relative = (f: File) => {
    const path = f.webkitRelativePath || f.name;
    const slash = path.indexOf('/');
    return f.webkitRelativePath && slash >= 0 ? path.slice(slash + 1) : path;
  };
  const manifestFile = files.find((f) => relative(f) === 'manifest.json');
  if (!manifestFile) throw new MarketError('market.noManifest', 400, 'no manifest.json');
  let manifest: Record<string, unknown>;
  try {
    manifest = JSON.parse(await manifestFile.text()) as Record<string, unknown>;
  } catch {
    throw new MarketError('market.noManifest', 400, 'manifest.json is not JSON');
  }
  if (manifest.needs !== undefined && manifest.needs !== null) throw new MarketError('market.appNeeds', 400, 'needs');
  const body: Record<string, string> = {};
  for (const f of files) {
    const path = relative(f);
    if (path !== 'manifest.json') body[path] = await f.text();
  }
  const text = (key: string) => (typeof manifest[key] === 'string' ? (manifest[key] as string) : undefined);
  return {
    id: text('id') ?? '',
    name: text('name') ?? '',
    icon: text('icon'),
    rail: text('rail'),
    starters: Array.isArray(manifest.starters) ? (manifest.starters as string[]) : undefined,
    tools: manifest.tools !== null && typeof manifest.tools === 'object' ? (manifest.tools as Record<string, string[]>) : undefined,
    files: body,
  };
}
