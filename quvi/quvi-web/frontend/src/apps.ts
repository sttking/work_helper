import { authFetch } from './auth/token';
import { failure } from './session/api';

export interface AppSummary {
  id: string;
  name: string;
  /** A name of `APP_ICONS`; absent, or a name with no drawing here: none was chosen. */
  icon?: string | null;
  rail: string;
  bundleHash: string;
  /** Server name → the tools its manifest declares it calls. Absent: it calls none. */
  tools?: Record<string, string[]>;
  /** The Data Endpoint ids its manifest lets it call with `CallDataEndpoint` or `ReadDataEndpoint`. Absent: none declared, so any id. */
  dataEndpoints?: string[];
  /** How the voice speaks here to a person who chose nothing themselves. Absent: the app does not say. */
  voice?: { name?: string; tone?: string };
  /** An app the product ships (not one an organization uploaded). Absent: uploaded. */
  shipped?: boolean;
}

/** How widely an app is read: its owner only, the people picked, the Groups picked, or every usable account of the deployment. */
export type Visibility = 'PERSONAL' | 'USERS' | 'GROUPS' | 'ALL';

/** Where a listed app comes from, for the person asking. `managed`: someone else's, never shared with them, opened only as an operator. */
export type AppGroup = 'mine' | 'shared' | 'product' | 'organization' | 'managed';

/** An app as the server lists it for one person (QAP-C8): the summary plus the person's own marks. */
export interface ListedApp extends AppSummary {
  group: AppGroup;
  madeBy?: string | null;
  visibility?: Visibility | null;
  editable?: boolean;
  /** ISO-8601 instant; absent for an app picked from the market. */
  changedAt?: string | null;
  /** ISO-8601 instant of the person's last open. */
  openedAt?: string | null;
  starred: boolean;
  pinned: boolean;
  /** The person hid this shared app from their own list. */
  hidden?: boolean;
  /** The person's folder it stands in — the folders are the viewer's and never part of the app (CR-I23). */
  folderId?: string | null;
}

/** Why an app stands on the rail — the server decides (QAP-C7). */
export interface RailApp extends ListedApp {
  place: 'first' | 'pinned' | 'recent';
}

/** How many recent apps a person may choose for the rail; 0 is none. */
export const RECENT_APP_COUNTS = [0, 3, 5, 8] as const;
export type RecentAppCount = (typeof RECENT_APP_COUNTS)[number];

export interface Rail {
  items: RailApp[];
  /** What the person chose, or the product's own number. */
  recentApps: number;
  /** The server could not read all of it: an app missing here may still be the person's. */
  incomplete: boolean;
}

export type AppOrder = 'name' | 'opened' | 'changed';

export interface AppFolder {
  id: string;
  name: string;
  appIds: string[];
}

/** What each group would hold if picked, under the search and the folder asked. */
export interface AppCounts {
  all: number;
  mine: number;
  shared: number;
  product: number;
  organization: number;
  managed: number;
  hidden: number;
}

/** The apps before any filter: the person's own list, and what is kept out of it. */
export interface AppWhole {
  own: number;
  managed: number;
  hidden: number;
  /** Managed and hidden apps the person put in a folder — a count of the own list leaves them out. */
  filedAside: string[];
}

export interface AppPage {
  items: ListedApp[];
  total: number;
  page: number;
  size: number;
  folders: AppFolder[];
  counts: AppCounts;
  /** Every app the person can open, before any filter. */
  openable: number;
  whole: AppWhole;
  /** As the rail's: neither the apps nor the folders here are surely all the person has. */
  incomplete: boolean;
}

export interface AppPageQuery {
  q?: string;
  /** Absent: the person's own list, which holds no managed and no hidden app. `hidden`: the ones they hid. */
  group?: AppGroup | 'hidden';
  /** A folder id, or `none` for the apps in no folder; absent: all. */
  folder?: string;
  order?: AppOrder;
  /** 1-based. */
  page?: number;
  size?: number;
}

/** Folder `none` of {@link AppPageQuery}: the apps the person put in no folder. */
export const NO_FOLDER_FILTER = 'none';

const json = (body: unknown): RequestInit => ({ method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });

const asItems = (body: { items?: unknown }): ListedApp[] => (Array.isArray(body.items) ? (body.items as ListedApp[]) : []);

/** One page of the apps the person can open — the search, the order and the cut are the server's (QAP-C8). */
export async function fetchAppPage(query: AppPageQuery = {}): Promise<AppPage> {
  const params = new URLSearchParams();
  const q = query.q?.trim();
  if (q) params.set('q', q);
  if (query.group) params.set('group', query.group);
  if (query.folder) params.set('folder', query.folder);
  if (query.order) params.set('order', query.order);
  if (query.page !== undefined) params.set('page', String(query.page));
  if (query.size !== undefined) params.set('size', String(query.size));
  const text = params.toString();
  const res = await authFetch(`/api/apps${text === '' ? '' : `?${text}`}`);
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  const body = (await res.json()) as Partial<AppPage>;
  const counts = { all: 0, mine: 0, shared: 0, product: 0, organization: 0, managed: 0, hidden: 0, ...body.counts };
  const openable = typeof body.openable === 'number' ? body.openable : counts.all;
  return {
    items: asItems(body),
    total: typeof body.total === 'number' ? body.total : 0,
    page: typeof body.page === 'number' ? body.page : 1,
    size: typeof body.size === 'number' ? body.size : 20,
    folders: Array.isArray(body.folders) ? body.folders.map((f) => ({ ...f, appIds: Array.isArray(f.appIds) ? f.appIds : [] })) : [],
    counts,
    openable,
    whole: { own: openable, managed: 0, hidden: 0, filedAside: [], ...body.whole },
    incomplete: body.incomplete === true,
  };
}

/** What stands on the rail (QAP-C7): the app of the first screen, the pinned ones, the recent ones — the server decides which. */
export async function fetchRail(): Promise<Rail> {
  const res = await authFetch('/api/apps/rail');
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  const body = (await res.json()) as { items?: unknown; recentApps?: unknown; incomplete?: unknown };
  return {
    items: asItems(body) as RailApp[],
    recentApps: typeof body.recentApps === 'number' ? body.recentApps : 5,
    incomplete: body.incomplete === true,
  };
}

/** One app the person can open; null when the server says there is none for them (404). Throws when it could not look. */
export async function fetchApp(id: string): Promise<ListedApp | null> {
  const res = await authFetch(`/api/apps/${encodeURIComponent(id)}`);
  if (res.status === 404) return null;
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return (await res.json()) as ListedApp;
}

export async function pinApp(appId: string): Promise<void> {
  const res = await authFetch('/api/app-pins', json({ appId }));
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
}

export async function unpinApp(appId: string): Promise<void> {
  const res = await authFetch('/api/app-pins/delete', json({ appId }));
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
}

/** Stands the person's pins in this order; a pin left out keeps its place among the others. */
export async function orderPins(appIds: readonly string[]): Promise<void> {
  const res = await authFetch('/api/app-pins/order', json({ appIds }));
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
}

/** Hides an app shared with the person from their own list only. */
export async function hideApp(appId: string): Promise<void> {
  const res = await authFetch('/api/app-hides', json({ appId }));
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
}

export async function unhideApp(appId: string): Promise<void> {
  const res = await authFetch('/api/app-hides/delete', json({ appId }));
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
}

/** Replaces the person's whole folder slot; the server answers with what it kept. */
export async function saveAppFolders(folders: readonly AppFolder[]): Promise<AppFolder[]> {
  const res = await authFetch('/api/app-folders', json({ folders }));
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  const body = (await res.json()) as { folders?: AppFolder[] };
  return Array.isArray(body.folders) ? body.folders : [...folders];
}

/** Deletes an app the person may change; what it saved goes with it. */
export async function deleteApp(id: string): Promise<void> {
  const res = await authFetch(`/api/apps/${encodeURIComponent(id)}/delete`, json({}));
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
}

/** Makes the person's own copy of an app they can read, and answers the copy. */
export async function copyApp(id: string): Promise<AppSummary> {
  const res = await authFetch(`/api/apps/${encodeURIComponent(id)}/copy`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' });
  if (!res.ok) throw await failure(res);
  return (await res.json()) as AppSummary;
}

/**
 * The app of the person's first screen — the one that opens when they sign in; null when there is none. The app may no longer be in
 * the person's list.
 */
export async function fetchAppStar(): Promise<string | null> {
  const res = await authFetch('/api/app-stars');
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  const body = (await res.json()) as { appId?: unknown };
  return typeof body.appId === 'string' && body.appId !== '' ? body.appId : null;
}

/** Makes this app the person's first screen, in place of the one before. */
export async function starApp(appId: string): Promise<void> {
  const res = await authFetch('/api/app-stars', json({ appId }));
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
}

export async function unstarApp(): Promise<void> {
  const res = await authFetch('/api/app-stars/delete', json({}));
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
}

/**
 * The person opened this app's screen — it becomes their most recent (QAP-C7), and the agent counts a use when the app was picked
 * from the market (once a day). Nothing waits on it and a failure is silent: a use not counted never keeps a screen from
 * opening. The promise settles, never rejects, so a caller may refresh what the open changed.
 */
export function noteAppOpened(id: string): Promise<void> {
  return authFetch(`/api/apps/${encodeURIComponent(id)}/opens`, json({}))
    .then(() => undefined, () => undefined);
}

/** One Group the person may pick to share an app to. The id is the Group's number written as text — it never goes through a JS number. */
export interface ShareGroup {
  id: string;
  name: string;
}

/** The Groups the person may pick for GROUPS: every live Group for an operator, only their own otherwise (the server decides). */
export async function fetchShareGroups(): Promise<ShareGroup[]> {
  const res = await authFetch('/api/apps/share-groups');
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  const body = (await res.json()) as { items?: unknown };
  return Array.isArray(body.items) ? (body.items as ShareGroup[]).filter((g) => typeof g.id === 'string') : [];
}

/** Empty: the bundles come from this page's own origin. */
export async function fetchAppsOrigin(): Promise<string> {
  const res = await fetch('/api/apps/host');
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  const body = (await res.json()) as { origin?: unknown };
  return typeof body.origin === 'string' ? body.origin : '';
}

/** `/app/<id>` → the id; anything else → null. */
export function appIdOf(pathname: string): string | null {
  const match = /^\/app\/([^/]+)\/?$/.exec(pathname);
  return match ? decodeURIComponent(match[1]) : null;
}

export function appPath(id: string): string {
  return `/app/${encodeURIComponent(id)}`;
}

/**
 * A file of this bundle, or of the product's beside it, as a `data:` address; null for any other address. Read from the console's own origin,
 * which serves bundles also when the apps have an origin of their own.
 */
export async function readBundleFile(bundleHash: string, address: string): Promise<string | null> {
  const { pathname } = new URL(address, window.location.origin);
  if (!pathname.startsWith(`/apps-run/${bundleHash}/`)) return null;
  const res = await fetch(pathname, { credentials: 'omit' });
  if (!res.ok) return null;
  const blob = await res.blob();
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(reader.result as string);
    reader.onerror = () => reject(reader.error ?? new Error('unreadable'));
    reader.readAsDataURL(blob);
  });
}

/**
 * The app's frame address. `lang` is the console's language and rides here, not only in the host context, because a script of
 * the app can need it before the host answers its initialize — the chart kit of a moved report reads its words as it loads.
 */
export function appFrameUrl(origin: string, bundleHash: string, nonce: string, consoleOrigin: string, lang: string): string {
  const fragment = new URLSearchParams({ nonce, host: consoleOrigin, lang });
  // A browser keeps a page of a bundle for good. The query is another address, so one kept from before the reader was put in is not used.
  return `${origin}/apps-run/${bundleHash}/index.html?read=1#${fragment.toString()}`;
}
