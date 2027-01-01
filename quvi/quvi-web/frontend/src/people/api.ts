import { authFetch } from '../auth/token';

/** The people screens' calls. A refusal carries the agent's `code`; the screen picks the words. */

export class PeopleError extends Error {
  constructor(readonly code: string, readonly detail: string) {
    super(code);
  }
}

export const BUILT_IN_ROLES = ['SYSTEM_ADMIN', 'ACCESS_ADMIN', 'UNIVERSE_ADMIN', 'SL_EDITOR', 'SL_APPROVER', 'SL_MAINTAINER', 'AUDITOR'] as const;
export type RoleCode = (typeof BUILT_IN_ROLES)[number];
export const SL_LEVELS: RoleCode[] = ['SL_EDITOR', 'SL_APPROVER', 'SL_MAINTAINER'];
export const DEPLOYMENT_WIDE: RoleCode[] = ['SYSTEM_ADMIN', 'ACCESS_ADMIN'];
// Product vocabulary — the same words in every language.
export const ROLE_NAMES: Record<RoleCode, string> = {
  SYSTEM_ADMIN: 'System Admin',
  ACCESS_ADMIN: 'Access Admin',
  UNIVERSE_ADMIN: 'Universe Admin',
  SL_EDITOR: 'Semantic Layer Editor',
  SL_APPROVER: 'Semantic Layer Approver',
  SL_MAINTAINER: 'Semantic Layer Maintainer',
  AUDITOR: 'Auditor',
};
export const roleName = (code: string) => ROLE_NAMES[code as RoleCode] ?? code;

export interface Me {
  id: string;
  name: string;
  roles: string[];
  /** The person's Universes (those linked to their Groups), smallest first; absent from an agent that predates Groups. */
  universeIds?: number[];
  /** The Universe a conversation stands in when it names none. */
  defaultUniverseId?: number;
  /** Features a Group of theirs turned off — the server refuses them, and the screens leave their entries out. */
  featuresOff?: Feature[];
}

export type Feature = 'MESSAGES' | 'MARKET' | 'ANNOUNCEMENTS' | 'ORGANIZATION_CONTEXT' | 'PERSONAL_MCP_SERVERS'
  | 'CLOSED_SERVERS_IN_APPS';

/** Something `/api/me` answers changed (the default Universe) — whoever holds `Me` reads it again. */
export const ME_CHANGED = 'quvi:me-changed';
export function announceMeChanged(): void {
  window.dispatchEvent(new Event(ME_CHANGED));
}
export interface Account {
  id: string;
  name: string;
  roles: string[];
  idpRoles: string[];
  customRoles: string[];
  universeId?: number;
  state: 'active' | 'revoked' | 'expired';
  expiresAt?: number;
  revokedAt?: number;
  hasPassword: boolean;
  mustChangePassword: boolean;
  secondStep: boolean;
  issueReason?: string;
  /** How far the screen check door enters this account. */
  uiProbe?: 'OFF' | 'READ_ONLY' | 'FULL';
  /** The account's Universes, through its Groups; `universeId` is its default one. */
  universeIds?: number[];
  /** The Groups it is a member of now. */
  groupIds?: string[];
}
export interface AccountList {
  items: Account[];
  canChange: boolean;
  passwordLogin: boolean;
}
export interface AccountInput {
  id?: string;
  name?: string;
  roles?: string[];
  expiresAt?: number;
  issueReason?: string;
  /** Create only. Left out, a password is made only while no IdP is connected. */
  withPassword?: boolean;
}
export interface BuiltInRole {
  code: string;
  deploymentWide: boolean;
  idpGrantable: boolean;
  holders: number;
}
export interface RoleIdpMapping {
  role: string;
  attribute: string;
  value: string;
}
export interface RoleIdpPreview {
  lines: { mapping: RoleIdpMapping; result: 'takes' | 'noMatch' | 'deploymentWide' }[];
  roles: string[];
}
export interface SignupCode {
  id: string;
  roles: string[];
  universeId: number;
  /** quring groups an admitted account becomes a direct member of. */
  groupIds?: string[];
  maxUses: number;
  usedCount: number;
  expiresAt: number;
  revokedAt?: number;
  state: 'usable' | 'revoked' | 'expired' | 'spent';
  createdBy: string;
  createdAt: number;
  accountExpiresAt?: number;
  issueReason?: string;
}
export interface SignupCodeInput {
  roles?: string[];
  universeId?: number;
  groupIds?: string[];
  maxUses?: number;
  expiresAt?: number;
  accountExpiresAt?: number;
  issueReason?: string;
}
export interface Permission {
  name: string;
  component: string;
  description: string;
}
export interface CustomRole {
  id: string;
  name: string;
  description?: string;
  permissions: string[];
  holders: string[];
  idpMappings: { attribute: string; value: string }[];
}

export type GroupSource = 'QURING' | 'IDP';
export interface Restrictions {
  toolsOff: string[];
  /** Registered model ids its members may choose; empty means the Group names no list. */
  models: string[];
  toolsAsk: string[];
  /** Registered MCP Servers only members of a Group naming them meet; left out of a write, they are kept. */
  serversOnly?: string[];
  /** Features its members do not have; left out of a write, they are kept. */
  featuresOff?: Feature[];
}
/**
 * One Group. A caller who reads only the names of their own Groups gets `id` and `name` alone. `members` are the accounts
 * listed in it — not those its join condition admits, which are judged at each read.
 */
export interface Group {
  id: string;
  name: string;
  source?: GroupSource;
  idpKey?: string;
  universeIds?: number[];
  joinCondition?: string;
  members?: string[];
  restrictions?: Restrictions;
  madeForUniverseId?: number;
  updatedAt?: number;
  updatedBy?: string;
}
export interface GroupList {
  items: Group[];
  /** Makes, renames and deletes quring groups and changes their members. */
  canMake: boolean;
  /** Links and unlinks Universes. */
  canLink: boolean;
  /** Sets what a Group narrows. */
  canRestrict: boolean;
}
export interface KeptAttribute {
  name: string;
  values: string[];
  /** Given as a list — a token carries it as one. */
  list: boolean;
  source: 'IDP' | 'ADMIN';
}

/** The SCIM door's token: whether one is issued, since when, and the address the IdP's SCIM client is given. */
export interface ScimToken {
  issued: boolean;
  issuedAt?: number;
  scimUrl: string;
}
/** A token just issued — the only answer that carries it. */
export interface ScimTokenIssued {
  token: string;
  issuedAt: number;
  scimUrl: string;
}
/** An IdP value kept as the Request Attribute `name`: a SCIM User attribute path, or an ID token claim's name. */
export interface AttributeMapping {
  from: string;
  name: string;
}
/** Which IdP values become kept Request Attributes, and the claim a sign-in reads its Groups from (`''` for none). */
export interface IdpMappings {
  groupClaim: string;
  scim: AttributeMapping[];
  claims: AttributeMapping[];
}

async function call<T>(path: string, body?: unknown, method = body === undefined ? 'GET' : 'POST'): Promise<T> {
  const res = await authFetch(path, {
    method,
    headers: body === undefined || body === null ? undefined : { 'Content-Type': 'application/json' },
    body: body === undefined || body === null ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  const json = (text === '' ? {} : JSON.parse(text)) as Record<string, unknown>;
  if (!res.ok) {
    throw new PeopleError(typeof json.code === 'string' ? json.code : `http.${res.status}`,
      typeof json.message === 'string' ? json.message : '');
  }
  return json as T;
}

const user = (id: string) => `/api/admin/users/${encodeURIComponent(id)}`;

export const me = () => call<Me>('/api/me');

export const listAccounts = () => call<AccountList>('/api/admin/users');
export const createAccount = (input: AccountInput) =>
  call<{ account: Account; password?: string }>('/api/admin/users', input);
export const updateAccount = (id: string, input: AccountInput) => call<Account>(user(id), input);
export const replaceRoles = (id: string, roles: string[]) => call<Account>(`${user(id)}/roles`, { roles });
export const changeExpiry = (id: string, expiresAt: number | undefined) =>
  call<Account>(`${user(id)}/expiry`, expiresAt === undefined ? {} : { expiresAt });
export const revokeAccount = (id: string) => call<Account>(`${user(id)}/revoke`, null, 'POST');
export const restoreAccount = (id: string) => call<Account>(`${user(id)}/restore`, null, 'POST');
export const deleteAccount = (id: string) => call<unknown>(`${user(id)}/delete`, null, 'POST');
export const resetPassword = (id: string) => call<{ password: string }>(`${user(id)}/reset-password`, null, 'POST');
export const removePassword = (id: string) => call<Account>(`${user(id)}/remove-password`, null, 'POST');
export const resetSecondFactor = (id: string) => call<Account>(`${user(id)}/reset-second-factor`, null, 'POST');

export const listBuiltInRoles = () => call<{ items: BuiltInRole[] }>('/api/admin/roles');
export const listRoleMappings = () => call<{ items: RoleIdpMapping[]; idpSignIn: boolean }>('/api/admin/role-idp-mappings');
export const replaceRoleMappings = (mappings: RoleIdpMapping[]) =>
  call<{ items: RoleIdpMapping[]; idpSignIn: boolean }>('/api/admin/role-idp-mappings', { mappings });
export const previewRoleMappings = (mappings: RoleIdpMapping[], attributes: unknown) =>
  call<RoleIdpPreview>('/api/admin/role-idp-mappings/preview', { mappings, attributes });

// The wire omits nulls and false — an absent flag reads as no.
export const readScimToken = () => call<Partial<ScimToken>>('/api/admin/scim/token').then((r): ScimToken => ({
  issued: r.issued === true, issuedAt: r.issuedAt, scimUrl: r.scimUrl ?? '/scim/v2',
}));
/** Issues a token, or replaces the one issued — that one stops at once. */
export const issueScimToken = () => call<ScimTokenIssued>('/api/admin/scim/token', null, 'POST');
export const revokeScimToken = () => call<unknown>('/api/admin/scim/token/delete', null, 'POST');
const mappingsOf = (r: Partial<IdpMappings>): IdpMappings => ({
  groupClaim: r.groupClaim ?? '', scim: r.scim ?? [], claims: r.claims ?? [],
});
export const readIdpMappings = () => call<Partial<IdpMappings>>('/api/admin/idp/mappings').then(mappingsOf);
/** Replaces all three; an empty `groupClaim` removes it. */
export const replaceIdpMappings = (m: IdpMappings) => call<Partial<IdpMappings>>('/api/admin/idp/mappings', m).then(mappingsOf);

export const listSignupCodes =() => call<{ items: SignupCode[] }>('/api/admin/signup-codes');
export const issueSignupCode = (input: SignupCodeInput) =>
  call<{ code: string; signupCode: SignupCode }>('/api/admin/signup-codes', input);
export const revokeSignupCode = (id: string) =>
  call<SignupCode>(`/api/admin/signup-codes/${encodeURIComponent(id)}/delete`, null, 'POST');

const group = (id: string) => `/api/admin/groups/${encodeURIComponent(id)}`;

// The wire omits nulls and false — an absent flag reads as no.
export const listGroups = () => call<Partial<GroupList>>('/api/admin/groups').then((l): GroupList => ({
  items: l.items ?? [], canMake: l.canMake === true, canLink: l.canLink === true, canRestrict: l.canRestrict === true,
}));
export const makeGroup = (input: { name: string; joinCondition?: string }) => call<Group>('/api/admin/groups', input);
/** An absent field is kept; an empty `joinCondition` removes it. */
export const changeGroup = (id: string, input: { name?: string; joinCondition?: string }) => call<Group>(group(id), input);
export const deleteGroup = (id: string) => call<unknown>(`${group(id)}/delete`, null, 'POST');
export const changeMembers = (id: string, add: string[], remove: string[]) => call<Group>(`${group(id)}/members`, { add, remove });
export const linkUniverses = (id: string, universeIds: number[]) => call<Group>(`${group(id)}/universes`, { universeIds });
export const setRestrictions = (id: string, r: Restrictions) => call<Group>(`${group(id)}/restrictions`, r);

export const listAttributes = (userId: string) =>
  call<{ items?: KeptAttribute[] }>(`${user(userId)}/attributes`).then((r) => r.items ?? []);
/** `value`: a string, or a list of strings. */
export const keepAttribute = (userId: string, name: string, value: string | string[]) =>
  call<KeptAttribute>(`${user(userId)}/attributes`, { name, value });
export const dropAttribute = (userId: string, name: string) => call<unknown>(`${user(userId)}/attributes/delete`, { name });

export const listPermissions = () => call<{ items: Permission[] }>('/api/admin/permissions');
export const listCustomRoles = () => call<{ items: CustomRole[] }>('/api/admin/custom-roles');
export const createCustomRole = (input: { name: string; description?: string; permissions: string[] }) =>
  call<CustomRole>('/api/admin/custom-roles', input);
export const updateCustomRole = (id: string, input: { name?: string; description?: string; permissions?: string[] }) =>
  call<CustomRole>(`/api/admin/custom-roles/${encodeURIComponent(id)}`, input);
export const replaceHolders = (id: string, holders: string[]) =>
  call<CustomRole>(`/api/admin/custom-roles/${encodeURIComponent(id)}/holders`, { holders });
export const replaceCustomRoleMappings = (id: string, mappings: { attribute: string; value: string }[]) =>
  call<CustomRole>(`/api/admin/custom-roles/${encodeURIComponent(id)}/idp-mappings`, { mappings });

/**
 * Who sees the Users screen and which of its tabs; the agent still judges every call. `seesAll`: reads every
 * account, so the Universe column tells rows apart. The Groups tab goes to whoever reads Groups there — Access Admin,
 * System Admin and Universe Admin; anyone else reads only their own Groups' names, and not on this screen.
 */
export function screensFor(roles: string[]) {
  const has = (r: RoleCode) => roles.includes(r);
  const accessAdmin = has('ACCESS_ADMIN');
  const seesAll = accessAdmin || has('SYSTEM_ADMIN');
  const reader = seesAll || has('UNIVERSE_ADMIN');
  return {
    users: reader, codes: reader, roles: reader, groups: reader, 'custom-roles': accessAdmin, idp: accessAdmin, change: accessAdmin, seesAll,
  };
}
