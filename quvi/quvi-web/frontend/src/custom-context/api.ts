import { authFetch } from '../auth/token';

/**
 * The Orchestrator's memories and skills quring keeps (`/api/custom-context/**`, `/api/admin/custom-context/**`). Ids are
 * decimal strings and times epoch milliseconds. A refusal carries the agent's `code`; the screen picks the words.
 */
export class CustomContextError extends Error {
  constructor(readonly code: string, readonly status: number, message: string) {
    super(message);
  }
}

export type Kind = 'MEMORY' | 'SKILL';
export type Owner = 'ORGANIZATION' | 'GROUP' | 'PERSON';

export interface Item {
  id: string;
  owner: Owner;
  kind: Kind;
  name: string;
  /** A skill's application condition; absent for a memory. */
  description?: string;
  body?: string;
  on: boolean;
  updatedAt?: number;
  updatedBy?: string;
  /** The owning Group's id — only for a GROUP item. */
  groupId?: string;
}

/** A Group's items — shown read-only to its members and to whoever writes or approves shared items (ACC-C16 row 2a). */
export interface GroupItems {
  groupId: string;
  name: string;
  items: Item[];
}

/**
 * On but not loading — `PRODUCT_SKILL_NAME`: a Product skill has its name; `PLACEMENT`: it is placed at an agent that loads no
 * personal item, and {@link loadHere} moves it.
 */
export interface NotLoading {
  id: string;
  name: string;
  missing: string;
}

export type ChangeAction = 'CREATE' | 'EDIT' | 'ON' | 'OFF' | 'DELETE';
export type ChangeState = 'PENDING' | 'APPROVED' | 'DECLINED' | 'CANCELED';

export interface ItemValues {
  kind: Kind;
  name: string;
  description?: string;
  body?: string;
  on: boolean;
}

/**
 * An Approval Request for one organization or Group item. `before` is absent for a CREATE, `after` for a DELETE; `groupId` names
 * the Group whose item it changes, absent for an organization item.
 */
export interface Change {
  id: string;
  action: ChangeAction;
  itemId?: string;
  kind: Kind;
  name: string;
  before?: ItemValues;
  after?: ItemValues;
  requestedBy: string;
  requestedAt: number;
  state: ChangeState;
  decidedBy?: string;
  decidedAt?: number;
  groupId?: string;
}

export interface Overview {
  /** The deployment's personal context setting — registration follows it. */
  personalEnabled: boolean;
  /** Whether my items load into a conversation in the Universe asked about; `notLoading` is judged by it. */
  personalLoads: boolean;
  canWriteOrganization: boolean;
  canApprove: boolean;
  organization: Item[];
  personal: Item[];
  /** The PENDING Approval Requests the caller may see. */
  changes: Change[];
  notLoading: NotLoading[];
  /** The Groups whose items the caller sees, in name order. */
  groups: GroupItems[];
}

export interface PersonItems {
  userId: string;
  personalEnabled: boolean;
  personal: Item[];
  notLoading: NotLoading[];
}

export type CommitTrigger = 'MANUAL' | 'BEFORE_AGENT_EDIT' | 'BEFORE_RESTORE' | 'RESTORE';

export interface Commit {
  id: number;
  at: number;
  trigger: CommitTrigger;
  restoredFrom?: number;
  names: string[];
}

export interface ItemInput {
  kind: Kind;
  name: string;
  description?: string;
  body: string;
}

export interface ChangeInput {
  action: ChangeAction;
  itemId?: string;
  kind?: Kind;
  name?: string;
  description?: string;
  body?: string;
  on?: boolean;
  /** Asks for a change to this Group's item rather than the organization's. */
  groupId?: string;
}

export interface ImportResult {
  requested: number;
  registered: number;
  skipped: number;
  warnings: string[];
}

async function call<T>(path: string, body?: unknown): Promise<T> {
  const res = await authFetch(path, body === undefined ? {} : {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
  });
  const text = await res.text();
  const json = (text === '' ? {} : JSON.parse(text)) as Record<string, unknown>;
  if (!res.ok) {
    throw new CustomContextError(typeof json.code === 'string' ? json.code : `http.${res.status}`, res.status,
      typeof json.message === 'string' ? json.message : `HTTP ${res.status}`);
  }
  return json as T;
}

const MINE = '/api/custom-context';
const personal = (id: string) => `${MINE}/personal/${encodeURIComponent(id)}`;
const person = (userId: string) => `/api/admin/custom-context/people/${encodeURIComponent(userId)}`;

// The wire omits nulls — an absent list reads as empty and an absent flag as false, so an answer that is not this one shows nothing.
/** `universeId`: the Universe the conversation stands in, if any. */
export const overview = (universeId?: number) => call<Partial<Overview>>(
  universeId === undefined ? MINE : `${MINE}?universeId=${universeId}`).then((o): Overview => ({
  personalEnabled: o.personalEnabled === true,
  personalLoads: o.personalLoads === true,
  canWriteOrganization: o.canWriteOrganization === true,
  canApprove: o.canApprove === true,
  organization: o.organization ?? [],
  personal: o.personal ?? [],
  changes: o.changes ?? [],
  notLoading: o.notLoading ?? [],
  groups: (o.groups ?? []).map((g) => ({ ...g, items: g.items ?? [] })),
}));

export const createPersonal = (input: ItemInput) => call<{ item: Item; turnedOff: string[] }>(`${MINE}/personal`, input);
export const editPersonal = (id: string, description: string | undefined, body: string) =>
  call<Item>(personal(id), { description, body });
export const setPersonalOn = (id: string, on: boolean) => call<{ turnedOff: string[] }>(`${personal(id)}/active`, { on });
/** Places the item where a conversation loads it. */
export const loadHere = (id: string) => call<{ turnedOff: string[] }>(`${personal(id)}/load-here`, {});
export const deletePersonal = (id: string) => call<unknown>(`${personal(id)}/delete`, {});

export const listCommits = () => call<{ commits: Commit[] }>(`${MINE}/personal/commits`).then((r) => r.commits ?? []);
/** `commit` is absent when nothing changed since the last one. */
export const commitNow = () => call<{ commit?: Commit }>(`${MINE}/personal/commits`, {});
export const restoreCommit = (id: number) => call<{ commit?: Commit }>(`${MINE}/personal/commits/${id}/restore`, {});

export const requestChange = (input: ChangeInput) => call<Change>(`${MINE}/organization/changes`, input);
export const listChanges = (state: ChangeState) =>
  call<{ changes: Change[] }>(`${MINE}/organization/changes?state=${state}`).then((r) => r.changes ?? []);
export const decideChange = (id: string, decision: 'approve' | 'decline' | 'cancel') =>
  call<Change>(`${MINE}/organization/changes/${encodeURIComponent(id)}/${decision}`, {});

export const personItems = (userId: string) => call<PersonItems>(person(userId));
export const createFor = (userId: string, input: ItemInput) =>
  call<{ item: Item; turnedOff: string[] }>(person(userId), input);
export const editFor = (userId: string, id: string, input: { name?: string; description?: string; body: string }) =>
  call<Item>(`${person(userId)}/${encodeURIComponent(id)}`, input);
export const setOnFor = (userId: string, id: string, on: boolean) =>
  call<{ turnedOff: string[] }>(`${person(userId)}/${encodeURIComponent(id)}/active`, { on });
export const deleteFor = (userId: string, id: string) => call<unknown>(`${person(userId)}/${encodeURIComponent(id)}/delete`, {});

/** `universeId`: the Universe a file without its own `universeId` was exported from — its items go to the Group made for it. */
export const importFile = (file: unknown, universeId?: number) =>
  call<ImportResult>(`/api/admin/custom-context/import${universeId === undefined ? '' : `?universeId=${universeId}`}`, file);

// ── 입력창 아래 줄과 내 컨텍스트 창이 같은 읽기를 나눈다 — 창에서 고치면 줄이 다시 읽는다. ──

const listeners = new Set<() => void>();

/** Something of mine changed — the status line reads again. */
export function myContextChanged(): void {
  listeners.forEach((l) => l());
}

export function onMyContextChanged(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}
