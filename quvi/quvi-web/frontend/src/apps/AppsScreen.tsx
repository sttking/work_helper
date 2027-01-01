import { Fragment, useCallback, useEffect, useMemo, useState, type ReactNode } from 'react';
import { useAskAgain } from '../askAgain';
import { Alert } from '../components/Alert';
import { AppIcon } from '../components/AppIcon';
import { AdminFilters, AdminFilterActions, AdminFilterSearch, AdminFilterSelect } from '../components/AdminFilters';
import { AdminList } from '../components/AdminList';
import { AdminPagination } from '../components/AdminPagination';
import { AdminTable, AdminTableEmpty, Clip } from '../components/AdminTable';
import { Button } from '../components/Button';
import { confirmDialog } from '../components/ConfirmDialog';
import { FormGroup } from '../components/FormGroup';
import { Icon } from '../components/Icon';
import { ListFolderNewButton, ListFolderRows, listFolderTableClass } from '../components/ListFolder';
import { NO_FOLDER, type FolderState } from '../components/listFolderCore';
import { Loading, LoadFailed } from '../components/Loading';
import { useTopLoading } from '../components/topLoading';
import { Modal } from '../components/Modal';
import { Person } from '../components/Person';
import { Segmented } from '../components/Segmented';
import { StartGuide } from '../components/StartGuide';
import { showAlert } from '../components/Toast';
import { describeFailure } from '../session/failure';
import { t, type StringKey } from '../i18n';
import { formatDateTime, formatTimestamp, useTimePrefs } from '../time';
import {
  NO_FOLDER_FILTER, appPath, copyApp, fetchAppPage, hideApp, pinApp, saveAppFolders, unhideApp, unpinApp,
  type AppFolder, type AppGroup, type AppOrder, type AppPage, type ListedApp, type Visibility,
} from '../apps';
import { useAppFileImport } from './AppImport';
import './apps-list.css';

const SEARCH_DEBOUNCE_MS = 300;
const COLLAPSE_KEY = 'quvi.apps.collapsedFolders';
const NAME_MAX = 100;

type GroupFilter = AppGroup | 'hidden' | '';
const GROUPS: readonly GroupFilter[] = ['', 'mine', 'shared', 'product', 'organization'];
const GROUP_LABEL: Record<GroupFilter, StringKey> = {
  '': 'apps.list.group.all',
  mine: 'apps.list.group.mine',
  shared: 'apps.list.group.shared',
  product: 'apps.list.group.product',
  organization: 'apps.list.group.organization',
  managed: 'apps.list.group.managed',
  hidden: 'apps.list.group.hidden',
};
// 읽는 범위 — 내 앱에만 보인다. 나만 읽는 앱은 말할 것이 없다.
const VISIBILITY_LABEL: Record<Exclude<Visibility, 'PERSONAL'>, StringKey> = {
  USERS: 'apps.list.visibility.users',
  GROUPS: 'apps.list.visibility.groups',
  ALL: 'apps.list.visibility.all',
};
const ORDERS: readonly AppOrder[] = ['name', 'opened', 'changed'];
const ORDER_LABEL: Record<AppOrder, StringKey> = {
  name: 'apps.list.order.name',
  opened: 'apps.list.order.opened',
  changed: 'apps.list.order.changed',
};

interface Query {
  q: string;
  group: GroupFilter;
  /** A folder id, `none`, or '' for all. */
  folder: string;
  order: AppOrder;
  page: number;
}

const NO_FOLDERS: AppFolder[] = [];
const FIRST: Query = { q: '', group: '', folder: '', order: 'name', page: 1 };

const isFiltered = (query: Query) => query.q !== '' || query.group !== '' || query.folder !== '';

// 폴더 id 는 서버가 `[A-Za-z0-9_-]{1,40}` 로 받는다.
const newFolderId = () => `f${Date.now().toString(36)}${Math.random().toString(36).slice(2, 8)}`;

function folderStateOf(folders: readonly AppFolder[]): FolderState {
  return {
    folders: folders.map((f) => ({ id: f.id, name: f.name })),
    assign: Object.fromEntries(folders.flatMap((f) => f.appIds.map((id) => [id, f.id] as const))),
  };
}

interface Props {
  /** Stars or unstars one app; true when it took (the caller says why when it did not). */
  onStar: (star: boolean, appId: string) => Promise<boolean>;
  /** A pin, a star or a copy changed what the rail holds. */
  onChanged: () => void;
}

/**
 * The list screen of every app the person can open (QAP-C8). The search, the order and the page are the server's — one
 * page is asked for at a time and the browser never filters. Folders are the person's own (CR-I23): the whole slot is saved
 * after every change.
 *
 * TEMPORARY: the screen's name (`apps.list.title`, "My apps") is a placeholder — the glossary has no name for the list screen
 * and the product owner has not picked one.
 */
export function AppsScreen({ onStar, onChanged }: Props) {
  const [text, setText] = useState('');
  const [query, setQuery] = useState<Query>(FIRST);
  const [reload, setReload] = useState(0);
  // `asked` is the query the page answers — while the next one is read, the count at the foot still speaks of this one.
  const [data, setData] = useState<(AppPage & { asked: Query }) | null>(null);
  const [failed, setFailed] = useState(false);
  // The last read gave less than the whole; the whole is asked for again.
  const [unread, setUnread] = useState<object | null>(null);
  // Null until a whole page was read: the slot is saved whole, so a change over folders nobody read would erase them.
  const [folderSlot, setFolders] = useState<AppFolder[] | null>(null);
  const folders = folderSlot ?? NO_FOLDERS;
  const [busy, setBusy] = useState<ReadonlySet<string>>(new Set());
  const [naming, setNaming] = useState<{ folder?: AppFolder } | null>(null);
  const importing = useAppFileImport();

  const change = useCallback((patch: Partial<Query>) => setQuery((cur) => ({ ...cur, page: 1, ...patch })), []);
  const refresh = useCallback(() => setReload((n) => n + 1), []);
  useAskAgain(unread, refresh);

  // A search that the person is still typing is not asked yet; a new one starts again from the first page.
  useEffect(() => {
    const word = text.trim();
    if (word === query.q) return;
    const timer = window.setTimeout(() => change({ q: word }), SEARCH_DEBOUNCE_MS);
    return () => window.clearTimeout(timer);
  }, [text, query.q, change]);

  useEffect(() => {
    let live = true;
    fetchAppPage({
      q: query.q, group: query.group || undefined, folder: query.folder || undefined, order: query.order, page: query.page,
    }).then(
      (page) => {
        if (!live) return;
        // A whole page already standing for this very question says more than one with apps missing.
        setData((cur) => (page.incomplete && cur !== null && !cur.incomplete && cur.asked === query ? cur : { ...page, asked: query }));
        if (!page.incomplete) setFolders(page.folders);
        setFailed(false);
        setUnread(page.incomplete ? {} : null);
      },
      () => { if (live) { setFailed(true); setUnread({}); } },
    );
    return () => { live = false; };
  }, [query, reload]);

  // A page past the end (the last app of it left) comes back empty with the real total — step back to the last one.
  useEffect(() => {
    if (data && data.items.length === 0 && data.total > 0 && query.page > 1) {
      setQuery((cur) => ({ ...cur, page: Math.max(1, Math.ceil(data.total / data.size)) }));
    }
  }, [data, query.page]);

  const folderState = useMemo(() => folderStateOf(folders), [folders]);
  // Each folder is counted over the whole list, not over this page (LF-C3).
  const folderCounts = useMemo(() => {
    const counts: Record<string, number> = {};
    let placed = 0;
    const aside = new Set(data?.whole.filedAside);
    folders.forEach((f) => {
      const own = f.appIds.filter((id) => !aside.has(id)).length;
      counts[f.id] = own;
      placed += own;
    });
    counts[NO_FOLDER] = Math.max(0, (data?.whole.own ?? 0) - placed);
    return counts;
  }, [folders, data]);

  const writeFolders = async (next: AppFolder[]): Promise<boolean> => {
    const before = folders;
    setFolders(next);
    try {
      setFolders(await saveAppFolders(next));
      return true;
    } catch {
      setFolders(before);
      showAlert(t('apps.list.folder.saveFailed'), 'error');
      return false;
    }
  };

  const moveTo = (appId: string, folderId: string) => {
    void writeFolders(folders.map((f) => ({ ...f, appIds: f.appIds.filter((id) => id !== appId).concat(f.id === folderId ? [appId] : []) })))
      .then((ok) => { if (ok && query.folder !== '') refresh(); });
  };

  const submitName = async (name: string): Promise<boolean> => {
    const target = naming?.folder;
    const ok = await writeFolders(target
      ? folders.map((f) => (f.id === target.id ? { ...f, name } : f))
      : [...folders, { id: newFolderId(), name, appIds: [] }]);
    if (ok) setNaming(null);
    return ok;
  };

  const removeFolder = async (id: string) => {
    const folder = folders.find((f) => f.id === id);
    if (!folder) return;
    if (!(await confirmDialog(t('apps.list.folder.deleteConfirm', { name: folder.name }), { danger: true, confirmLabel: t('part.delete') }))) return;
    if (await writeFolders(folders.filter((f) => f.id !== id)) && query.folder === id) change({ folder: '' });
  };

  const mark = (app: ListedApp, run: () => Promise<boolean | void>, failure: StringKey, reason?: (e: unknown) => string) => {
    setBusy((cur) => new Set(cur).add(app.id));
    run().then(
      (took) => {
        if (took === false) return;
        refresh();
        onChanged();
      },
      (e: unknown) => showAlert(reason ? t(failure, { reason: reason(e) }) : t(failure), 'error'),
    ).finally(() => setBusy((cur) => { const next = new Set(cur); next.delete(app.id); return next; }));
  };

  const star = (app: ListedApp) => mark(app, () => onStar(!app.starred, app.id), 'app.first.failed');
  const pin = (app: ListedApp) => mark(app, () => (app.pinned ? unpinApp(app.id) : pinApp(app.id)), 'apps.list.pin.failed');
  const hide = (app: ListedApp) => mark(app, () => (app.hidden ? unhideApp(app.id) : hideApp(app.id)), 'apps.list.hide.failed');
  const copy = (app: ListedApp) => mark(app, async () => {
    await copyApp(app.id);
    showAlert(t('apps.list.copy.done'), 'success');
  }, 'apps.list.copy.failed', describeFailure);

  const filtered = isFiltered(query);
  const counts = data?.incomplete ? undefined : data?.counts;
  // 남의 앱을 운영자로 보는 칸과 숨긴 칸은 담을 것이 있는 사람에게만 선다 — 고른 칸은 비어도 남아 돌아갈 자리를 잃지 않는다.
  const asides = (['managed', 'hidden'] as const).filter((g) => query.group === g || (data?.whole[g] ?? 0) > 0);
  const none = data !== null && !data.incomplete && data.openable === 0;
  const pageCount = data ? Math.max(1, Math.ceil(data.total / data.size)) : 1;

  useTopLoading(data === null && !failed, failed);

  if (none) {
    return (
      <div className="apps-list" role="region" aria-label={t('apps.list.title')}>
        <EmptyGuide onImport={importing.open} />
        {importing.field}
      </div>
    );
  }

  const rows = data?.items ?? [];
  const empty = failed ? <AdminTableEmpty><LoadFailed detail={t('apps.list.loadFailed')} /></AdminTableEmpty>
    : data === null ? <AdminTableEmpty><Loading /></AdminTableEmpty>
      : rows.length === 0 ? <AdminTableEmpty>{data.incomplete ? <Loading /> : t('apps.list.noMatch')}</AdminTableEmpty> : undefined;

  return (
    <AdminList className="apps-list" role="region" aria-label={t('apps.list.title')} data-testid="apps-list">
      <AdminFilters>
        <AdminFilterSearch placeholder={t('apps.list.search')} value={text} data-testid="apps-search" onChange={(e) => setText(e.target.value)} />
        <AdminFilterSelect className="apps-list__select" aria-label={t('apps.list.order')} value={query.order} data-testid="apps-order"
          onChange={(e) => change({ order: e.target.value as AppOrder })}>
          {ORDERS.map((o) => <option key={o} value={o}>{t(ORDER_LABEL[o])}</option>)}
        </AdminFilterSelect>
        {folders.length > 0 && (
          <AdminFilterSelect className="apps-list__select" aria-label={t('apps.list.folder.filter')} value={query.folder} set={query.folder !== ''}
            data-testid="apps-folder-filter" onChange={(e) => change({ folder: e.target.value })}>
            <option value="">{t('apps.list.folder.all')}</option>
            <option value={NO_FOLDER_FILTER}>{t('part.listFolder.none')}</option>
            {folders.map((f) => <option key={f.id} value={f.id}>{f.name}</option>)}
          </AdminFilterSelect>
        )}
        <AdminFilterActions>
          <Button size="sm" variant="secondary" busy={importing.busy} data-testid="apps-import" onClick={importing.open}>{t('apps.import')}</Button>
          {folderSlot !== null && <ListFolderNewButton data-testid="apps-new-folder" onClick={() => setNaming({})} />}
        </AdminFilterActions>
      </AdminFilters>
      <AdminFilters>
        <Segmented aria-label={t('apps.list.group.label')} value={query.group} onChange={(group) => change({ group })}
          options={[...GROUPS, ...asides].map((g) => ({
            value: g, label: t(GROUP_LABEL[g]), testId: `apps-group-${g || 'all'}`, count: counts === undefined ? null : counts[g || 'all'],
            faint: counts?.[g || 'all'] === 0,
          }))} />
      </AdminFilters>
      {unread !== null && !failed && <Alert tone="info" compact data-testid="apps-unread">{t('apps.unread')}</Alert>}

      <AdminTable edges stickyHead inertRows className={listFolderTableClass(folderState)} empty={empty}>
        <thead>
          <tr>
            <th>{t('apps.list.col.name')}</th>
            <th className="admin-table__actions"><span className="visually-hidden">{t('apps.list.col.actions')}</span></th>
          </tr>
        </thead>
        <tbody>
          {!failed && (
            <ListFolderRows items={rows} idOf={(a) => a.id} nameOf={(a) => a.name} folders={folderState} colSpan={2} collapseKey={COLLAPSE_KEY}
              filtered={filtered} counts={folderCounts} first={query.page === 1}
              onMove={moveTo} onRename={(f) => setNaming({ folder: folders.find((x) => x.id === f.id) })} onDelete={(f) => void removeFolder(f.id)}
              renderRow={(app, kit) => (
                <tr key={app.id} {...kit.rowProps} data-testid={`apps-row-${app.id}`}>
                  <td className="cell-fill cell-wrap apps-list__name-cell">
                    {kit.grip}
                    <a className="apps-list__name" href={appPath(app.id)} aria-label={app.name} aria-describedby={`apps-about-${app.id}`}>
                      <AppIcon icon={app.icon} name={app.name} size="md" />
                      <span className="apps-list__text">
                        <Clip text={app.name} />
                        <AppAbout app={app} asked={data?.asked.group ?? ''} />
                      </span>
                    </a>
                  </td>
                  <td className="admin-table__actions">
                    <div className="apps-list__actions">
                      <Button variant="ghost" size="xs" square className="apps-list__mark" aria-pressed={app.starred} disabled={busy.has(app.id)}
                        data-testid={`apps-star-${app.id}`} aria-label={t(app.starred ? 'app.first.remove' : 'app.first.add')}
                        data-tooltip={t(app.starred ? 'app.first.remove' : 'app.first.add')} onClick={() => star(app)}>
                        <Icon name="home" fill={app.starred ? 'currentColor' : 'none'} />
                      </Button>
                      <Button variant="ghost" size="xs" square className="apps-list__mark" aria-pressed={app.pinned} disabled={busy.has(app.id)}
                        data-testid={`apps-pin-${app.id}`} aria-label={t(app.pinned ? 'apps.list.unpin' : 'apps.list.pin')}
                        data-tooltip={t(app.pinned ? 'apps.list.unpin' : 'apps.list.pin')} onClick={() => pin(app)}>
                        <Icon name="pin" fill={app.pinned ? 'currentColor' : 'none'} />
                      </Button>
                      {app.group === 'shared' && (
                        <Button variant="ghost" size="xs" square className="apps-list__mark" disabled={busy.has(app.id)}
                          data-testid={`apps-hide-${app.id}`} aria-label={t(app.hidden ? 'apps.list.unhide' : 'apps.list.hide')}
                          data-tooltip={t(app.hidden ? 'apps.list.unhide' : 'apps.list.hide')} onClick={() => hide(app)}>
                          <Icon name={app.hidden ? 'eye' : 'eyeOff'} />
                        </Button>
                      )}
                      <Button variant="ghost" size="xs" square disabled={busy.has(app.id)} data-testid={`apps-copy-${app.id}`}
                        aria-label={t('apps.list.copy')} data-tooltip={t('apps.list.copy')} onClick={() => copy(app)}>
                        <Icon name="copy" />
                      </Button>
                    </div>
                  </td>
                </tr>
              )} />
          )}
        </tbody>
      </AdminTable>

      {/* 건수는 거르는 중일 때만, 표 아래에 선다 — 조건 줄에 끼어들면 치고 있던 검색칸이 밀린다. */}
      {data !== null && !failed && (
        <AdminPagination steps page={query.page} pageCount={pageCount} onPage={(page) => setQuery((cur) => ({ ...cur, page }))}
          note={isFiltered(data.asked) && data.total > 0
            ? <span data-testid="apps-total">{data.asked.q === '' ? t('apps.list.matched', { count: data.total })
              : t('apps.list.matchedWord', { word: data.asked.q, count: data.total })}</span>
            : undefined} />
      )}

      {importing.field}
      {naming && <FolderNameModal folder={naming.folder} onSubmit={submitName} onClose={() => setNaming(null)} />}
    </AdminList>
  );
}

/**
 * The line under the name: where the app comes from, who reads it (one's own) or who made it (a shared one), when it last
 * changed and when the person last opened it. `asked` is the group the page was asked for: what every row of it shares is not
 * said on each.
 */
function AppAbout({ app, asked }: { app: ListedApp; asked: GroupFilter }) {
  const prefs = useTimePrefs();
  const readBy = app.group === 'mine' && app.visibility && app.visibility !== 'PERSONAL' ? VISIBILITY_LABEL[app.visibility] : undefined;
  const parts: ReactNode[] = [
    app.group !== asked && <span data-testid={`apps-group-of-${app.id}`}>{t(GROUP_LABEL[app.group] ?? 'apps.list.group.organization')}</span>,
    readBy && <>{t('apps.list.readBy')} <span data-testid={`apps-visibility-of-${app.id}`}>{t(readBy)}</span></>,
    (app.group === 'shared' || app.group === 'managed') && app.madeBy
      && <>{t('apps.list.madeBy')} <span data-testid={`apps-made-by-of-${app.id}`}><Person userId={app.madeBy} /></span></>,
    timeOf('apps.list.changedAt', app.changedAt, prefs),
    timeOf('apps.list.openedAt', app.openedAt, prefs) ?? t('apps.list.neverOpened'),
  ].filter(Boolean);
  return (
    <span id={`apps-about-${app.id}`} className="apps-list__about">
      {parts.map((part, i) => <Fragment key={i}>{i > 0 && ' · '}{part}</Fragment>)}
    </span>
  );
}

function timeOf(label: StringKey, iso: string | null | undefined, prefs: ReturnType<typeof useTimePrefs>) {
  const ms = iso ? Date.parse(iso) : NaN;
  if (Number.isNaN(ms)) return undefined;
  return <time dateTime={iso ?? undefined} title={formatDateTime(ms, prefs)}>{t(label, { time: formatTimestamp(ms, prefs) })}</time>;
}

// 거르기 없이 비었으면 「없음」과 만드는 길을 한 카드에서 말하고 조건 줄·표 머리는 걷는다.
function EmptyGuide({ onImport }: { onImport: () => void }) {
  return (
    <StartGuide data-testid="apps-empty" title={t('apps.list.empty.title')} sub={t('apps.list.empty.sub')}
      steps={[
        { title: t('apps.list.empty.chat.title'), desc: t('apps.list.empty.chat.desc'), action: { label: t('app.guide.startChat'), href: '/' } },
        { title: t('apps.list.empty.market.title'), desc: t('apps.list.empty.market.desc') },
        { title: t('apps.list.empty.import.title'), desc: t('apps.list.empty.import.desc'), action: { label: t('apps.import'), variant: 'dark', onClick: onImport } },
      ]} />
  );
}

interface NameProps {
  /** Absent: a new folder. */
  folder?: AppFolder;
  /** True when it was saved — the window closes; false keeps it open with what was typed. */
  onSubmit: (name: string) => Promise<boolean>;
  onClose: () => void;
}

function FolderNameModal({ folder, onSubmit, onClose }: NameProps) {
  const [name, setName] = useState(folder?.name ?? '');
  const [saving, setSaving] = useState(false);
  const trimmed = name.trim();
  const tooLong = [...trimmed].length > NAME_MAX;
  const valid = trimmed !== '' && !tooLong && trimmed !== folder?.name;
  const submit = () => {
    if (!valid || saving) return;
    setSaving(true);
    void onSubmit(trimmed).finally(() => setSaving(false));
  };
  return (
    <Modal open onClose={onClose} title={t(folder ? 'apps.list.folder.renameTitle' : 'apps.list.folder.newTitle')} data-testid="apps-folder-name"
      footer={(
        <>
          <Button variant="dark" size="sm" onClick={onClose}>{t('part.cancel')}</Button>
          <Button variant="primary" size="sm" busy={saving} disabled={!valid} data-testid="apps-folder-save" onClick={submit}>
            {t(folder ? 'apps.list.folder.rename' : 'apps.list.folder.create')}
          </Button>
        </>
      )}>
      <FormGroup label={t('apps.list.folder.name')} htmlFor="appsFolderName" error={tooLong ? t('apps.list.folder.nameTooLong', { n: NAME_MAX }) : undefined}>
        <input id="appsFolderName" type="text" autoFocus autoComplete="off" value={name} onChange={(e) => setName(e.target.value)}
          onKeyDown={(e) => { if (e.key === 'Enter' && !e.nativeEvent.isComposing) { e.preventDefault(); submit(); } }} />
      </FormGroup>
    </Modal>
  );
}
