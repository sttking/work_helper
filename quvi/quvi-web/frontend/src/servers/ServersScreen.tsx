import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { AdminForm, AdminFormBar, AdminFormBody, AdminFormPanel } from '../components/AdminForm';
import { AdminTable } from '../components/AdminTable';
import { Alert } from '../components/Alert';
import { Button, ButtonLink } from '../components/Button';
import { Card } from '../components/Card';
import { EmptyState } from '../components/EmptyState';
import { InfoTip, InfoTipHead } from '../components/InfoTip';
import { KvList } from '../components/KvList';
import { LoadFailed, Loading } from '../components/Loading';
import { useTopLoading } from '../components/topLoading';
import { Modal } from '../components/Modal';
import { Person } from '../components/Person';
import { Pill } from '../components/Pill';
import { StatusBadge } from '../components/StatusBadge';
import { Tabs, tabPanelProps } from '../components/Tabs';
import { showAlert } from '../components/Toast';
import { Toggle } from '../components/Toggle';
import { DESKTOP_PATH } from '../desktop/api';
import { nativeViewStands, neededStrip, onNativeView, roomOf } from '../desktop/nativeView';
import { t, type StringKey } from '../i18n';
import { formatDateTime } from '../time';
import {
  addBoxPattern, addDomainUser, getBoxes, getServers, removeBoxPattern, removeDomainUser, serverSpace, ServersRefused, setBoxSwitch,
  setPersonSwitch, WORKSPACE_TOKENS, type BoxesView, type CustomerServer, type DomainUsers, type ServerPerson, type ServerRow,
  type ServerSpace, type ServersView,
} from './api';
import { CommandRules, PatternList } from './CommandRules';
import { coveredAt } from './covered';
import { ServerAccount } from './ServerAccount';
import './servers.css';

// q-play's 서버 (`/servers`, web/src/servers/Servers.tsx · CustomerUsers.tsx · FleetTools.tsx · ServerAccount.tsx ·
// AgentSettings.tsx) on quring. In the desktop app the screen opens on its 작업 공간: the app draws its own page — host list, a
// tab per server, terminals and files on one connection — over the room this screen leaves for it, and the page passes only
// that rectangle, a host name and the colours (RD-C6). Its 목록·설정 face lists the reader's hosts and, to the managers, what
// they manage: a domain manager the people on each customer domain's list (RD-I29), its kept accounts and host key pins
// (RD-I31) and its always-ask patterns; a box manager each box's and each person's switch (RD-I30) and each box's always-ask
// patterns (RD-I4). Differs from q-play, each because quring's design moved it: a domain's own settings are the deployment's
// read-only files, so there is no [도메인 추가], no settings form and no [도메인 삭제]; jump projects are not quring's; recent
// ships are a registered packager's, not quring's (RD-I34). Person switches stood on q-play's 권한 관리 and stand here with the
// boxes'. ⚠ Hiding a control is not refusing — the server asks the Permission on every write.

type Face = 'workspace' | 'list';

const REFUSALS: Record<string, StringKey> = {
  empty: 'servers.refused.empty',
  'too-long': 'servers.refused.tooLong',
  duplicate: 'servers.refused.duplicate',
  'not-found': 'servers.refused.notFound',
  forbidden: 'servers.refused.forbidden',
};

function failed(e: unknown): string {
  if (e instanceof ServersRefused) return t(REFUSALS[e.reason] ?? 'servers.notSaved');
  return t('servers.notSaved');
}

const ROUTES: Record<string, StringKey> = {
  vpn: 'servers.route.vpn',
  jump: 'servers.route.jump',
  customer_vpn: 'servers.route.customer_vpn',
};
const routeWord = (route: string | null) => (route === null ? t('servers.routeNone') : ROUTES[route] ? t(ROUTES[route]) : route);

/** `userId` — the reader, whose own switch cannot be changed. */
export function ServersScreen({ userId }: { userId?: string }) {
  const space = serverSpace();
  const [face, setFace] = useState<Face>(space !== null ? 'workspace' : 'list');

  const openInSpace = (host: string) => {
    setFace('workspace');
    space?.open(host);
  };

  return (
    <AdminForm className="sv" data-testid="servers">
      <AdminFormBar>
        <Tabs idPrefix="sv" value={face} onChange={setFace} aria-label={t('servers.title')}
          tabs={[
            { id: 'workspace', label: t('servers.tab.workspace'), testId: 'servers-tab-workspace' },
            { id: 'list', label: t('servers.tab.list'), testId: 'servers-tab-list' },
          ]} />
        {face === 'workspace' && space !== null && <InfoTip text={t('servers.workspaceHint')} />}
      </AdminFormBar>
      {face === 'workspace'
        ? (
          <div className="sv-ws" {...tabPanelProps('sv', 'workspace')}>
            {space !== null ? <WorkspaceArea space={space} /> : <NeedApp />}
          </div>
        )
        : (
          <AdminFormBody {...tabPanelProps('sv', 'list')}>
            <ServerList inApp={space !== null} userId={userId} onOpen={openInSpace} />
          </AdminFormBody>
        )}
    </AdminForm>
  );
}

/** A plain browser, or an app from before the work space: the region says the app draws it. */
function NeedApp() {
  return (
    <EmptyState data-testid="servers-need-app">
      <h3>{t('servers.needApp')}</h3>
      <p className="settings-hint">{t('servers.needAppHint')}</p>
      <ButtonLink variant="primary" size="sm" href={DESKTOP_PATH}>{t('servers.getApp')}</ButtonLink>
    </EmptyState>
  );
}

const NOTICE_GAP = 8;

/**
 * The room the app's work space is drawn in: from under the tab strip to the bottom of the window, as wide as the shell's
 * body. Its rectangle goes to the app whenever it moves (the window, the rail folding); leaving the face takes the space
 * down. A dialog over it takes it down too, since the app draws above the whole page; notices and the voice's panel only make
 * it smaller, so that a terminal stays in sight.
 */
function WorkspaceArea({ space }: { space: ServerSpace }) {
  const ref = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const area = ref.current;
    if (area === null) return;
    const column = area.closest('.shl-body') ?? document.body;
    let last = '';
    const send = () => {
      const r = roomOf(area);
      const notices = document.querySelector('.toast-container')?.getBoundingClientRect();
      const top = notices && notices.height > 0 ? Math.max(r.top, notices.bottom + NOTICE_GAP) : r.top;
      const box = { x: r.left, y: top, width: r.right - r.left, height: Math.max(0, r.bottom - neededStrip() - top) };
      const down = coveredAt({ left: box.x, top: box.y, right: box.x + box.width, bottom: box.y + box.height });
      const now = down ? 'hidden' : `${box.x},${box.y},${box.width},${box.height}`;
      if (now === last) return;
      last = now;
      if (down) space.hide();
      else space.show(box);
    };
    const leaves = nativeViewStands(area);
    const unheard = onNativeView(send);
    send();
    let frame = 0;
    const soon = () => {
      if (frame === 0) frame = requestAnimationFrame(() => { frame = 0; send(); });
    };
    const cover = typeof MutationObserver === 'undefined' ? null : new MutationObserver(soon);
    cover?.observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['role', 'aria-modal', 'class', 'hidden'] });
    // The space draws in the console's theme, and follows a change of it.
    const paint = () => {
      const css = getComputedStyle(document.documentElement);
      const tokens: Record<string, string> = {};
      for (const k of WORKSPACE_TOKENS) {
        const v = css.getPropertyValue(k).trim();
        if (v !== '') tokens[k] = v;
      }
      space.style({ scheme: document.documentElement.dataset.theme === 'dark' ? 'dark' : 'light', tokens });
    };
    paint();
    const theme = typeof MutationObserver === 'undefined' ? null : new MutationObserver(paint);
    theme?.observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme', 'data-palette', 'style'] });
    const ro = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(send);
    ro?.observe(column);
    ro?.observe(area);
    window.addEventListener('resize', send);
    return () => {
      ro?.disconnect();
      theme?.disconnect();
      cover?.disconnect();
      cancelAnimationFrame(frame);
      window.removeEventListener('resize', send);
      unheard();
      leaves();
      space.hide();
    };
  }, [space]);
  return <div ref={ref} className="sv-ws__area" aria-label={t('servers.tab.workspace')} data-testid="servers-workspace" />;
}

/** The 목록·설정 face: the reader's hosts, a customer domain's people in its window, and the internal boxes' switches. */
function ServerList({ inApp, userId, onOpen }: { inApp: boolean; userId?: string; onOpen: (host: string) => void }) {
  const [data, setData] = useState<ServersView | null>(null);
  const [fail, setFail] = useState(false);
  const [open, setOpen] = useState<string | null>(null);

  const load = useCallback(() => getServers().then((v) => { setData(v); setFail(false); }, () => setFail(true)), []);
  useEffect(() => void load(), [load]);

  useTopLoading(data === null && !fail, fail);
  if (fail) return <AdminFormPanel wide><LoadFailed detail={t('servers.loadFailed')} /></AdminFormPanel>;
  if (data === null) return <AdminFormPanel wide><Loading /></AdminFormPanel>;

  // Inside the app an internal row would only repeat the space's own host list.
  const rows = data.rows.filter((r) => !inApp || r.customer !== null);
  const opened = open === null ? undefined : data.rows.find((r) => r.customer?.name === open)?.customer ?? undefined;
  const changed = (name: string, change: (c: CustomerServer) => CustomerServer) => setData((d) => d === null ? d : {
    ...d,
    rows: d.rows.map((r) => (r.customer?.name === name ? { ...r, customer: change(r.customer) } : r)),
  });

  return (
    <>
      <AdminFormPanel wide>
        <h3 className="settings-title">
          <InfoTipHead>
            <span>{t('servers.title')}</span>
            <InfoTip text={`${t('servers.intro')}\n${t(data.canManageDomains ? 'servers.introManage' : 'servers.introReadOnly')}`} />
          </InfoTipHead>
        </h3>
        {!data.reachAvailable && (
          <Alert tone="warning" className="sv-sec" summary={t('servers.reachUnreadable')}
            detail={[{ message: t('servers.reachUnreadableHint') }]} />
        )}
        {!inApp && rows.length > 0 && (
          <p className="settings-hint sv-hint">{t('servers.openInApp')} · <a href={DESKTOP_PATH}>{t('servers.getApp')}</a></p>
        )}
        {rows.length === 0 && data.reachAvailable
          ? (
            <Card>
              <EmptyState>
                <h3>{t('servers.none')}</h3>
                <p className="settings-hint">{t('servers.noneHint')}</p>
              </EmptyState>
            </Card>
          )
          : rows.length > 0 && (
            <Card flush>
              <AdminTable compact data-testid="servers-rows">
                <thead>
                  <tr>
                    <th>{t('servers.col.host')}</th>
                    <th>{t('servers.col.kind')}</th>
                    <th>{t('servers.col.route')}</th>
                    <th>{t('servers.col.target')}</th>
                    <th className="admin-table__actions" />
                  </tr>
                </thead>
                <tbody>
                  {rows.map((r) => <Row key={`${r.kind}:${r.host}`} r={r} inApp={inApp} onOpen={onOpen} onPeople={setOpen} />)}
                </tbody>
              </AdminTable>
            </Card>
          )}
      </AdminFormPanel>
      <Boxes userId={userId} />
      {opened !== undefined && (
        <DomainWindow d={opened} route={data.rows.find((r) => r.customer?.name === opened.name)?.route ?? null}
          candidates={data.candidates} readOnly={data.readOnlyCommands ?? []} canManage={data.canManageDomains}
          onUsers={(users) => changed(opened.name, (c) => ({ ...c, users }))}
          onDomain={(next) => changed(opened.name, (c) => ({ ...next, users: c.users }))}
          onPatterns={(alwaysAsk) => changed(opened.name, (c) => ({ ...c, alwaysAsk }))} onClose={() => setOpen(null)} />
      )}
    </>
  );
}

function Row({ r, inApp, onOpen, onPeople }: {
  r: ServerRow;
  inApp: boolean;
  onOpen: (host: string) => void;
  onPeople: (name: string) => void;
}) {
  const d = r.customer;
  return (
    <tr data-host={r.host}>
      <td><span className="sv-host">{r.host}</span></td>
      <td>
        <Pill tone={r.kind === 'internal' ? 'neutral' : 'blue'}>{t(r.kind === 'internal' ? 'servers.kind.internal' : 'servers.kind.customer')}</Pill>
        {r.tier !== null && <Pill className="sv-tier">{t('servers.tier', { n: r.tier })}</Pill>}
      </td>
      <td>{routeWord(r.route)}</td>
      <td className="cell-wrap">
        {d === null ? '—' : (
          <span className="sv-target">
            <span className="sv-mono">{d.targetHost}</span>
            <span className="sv-mono">{d.targetDir}</span>
            <span>{t(d.auth === 'password' ? 'servers.authPassword' : 'servers.authKey')}</span>
            <span>{t(d.agentAllowed ? 'servers.agentOn' : 'servers.agentOff')}</span>
            {d.auth === 'password' && <span>{t(d.hasAccount ? 'servers.accountKept' : 'servers.accountNone')}</span>}
            {d.auth === 'password' && <span>{t(d.hostKeyPinned ? 'servers.hostKeyPinned' : 'servers.hostKeyNotPinned')}</span>}
          </span>
        )}
      </td>
      <td className="admin-table__actions">
        {d !== null && (
          <Button size="xs" variant="secondary" aria-label={t('servers.peopleOf', { host: r.host })} onClick={() => onPeople(d.name)}>
            {t('servers.people')}
          </Button>
        )}
        {inApp && (
          <Button size="xs" variant="secondary" aria-label={t('servers.openOf', { host: r.host })} onClick={() => onOpen(r.host)}>
            {t('servers.open')}
          </Button>
        )}
      </td>
    </tr>
  );
}

/**
 * A customer domain's window: its settings as the deployment's file writes them, a `password` domain's kept accounts and host
 * key pins, its command rules and always-ask patterns, and who may use it.
 */
function DomainWindow({ d, route, candidates, readOnly, canManage, onUsers, onDomain, onPatterns, onClose }: {
  d: CustomerServer;
  route: string | null;
  candidates: ServerPerson[];
  readOnly: string[];
  canManage: boolean;
  onUsers: (u: DomainUsers) => void;
  onDomain: (d: CustomerServer) => void;
  onPatterns: (patterns: string[]) => void;
  onClose: () => void;
}) {
  return (
    <Modal open onClose={onClose} title={d.name} scroll data-testid="servers-domain">
      <h4 className="settings-title">
        <InfoTipHead><span>{t('servers.domain.settings')}</span><InfoTip text={t('servers.domain.settingsHint')} /></InfoTipHead>
      </h4>
      <KvList items={[
        { label: t('servers.domain.targetHost'), value: <span className="sv-mono">{d.targetHost}</span> },
        { label: t('servers.domain.targetDir'), value: <span className="sv-mono">{d.targetDir}</span> },
        { label: t('servers.domain.jumpHost'), value: d.jumpHost === null ? t('servers.noValue') : <span className="sv-mono">{d.jumpHost}</span> },
        { label: t('servers.domain.auth'), value: t(d.auth === 'password' ? 'servers.authPassword' : 'servers.authKey') },
        { label: t('servers.domain.agent'), value: t(d.agentAllowed ? 'servers.agentOn' : 'servers.agentOff') },
        { label: t('servers.domain.myRoute'), value: routeWord(route) },
      ]} />
      {d.auth === 'password' && <ServerAccount d={d} canManage={canManage} onDomain={onDomain} />}
      <CommandRules key={`rules:${d.name}`} name={d.name} patterns={d.alwaysAsk ?? []} canManage={canManage} readOnly={readOnly}
        onPatterns={onPatterns} />
      <DomainUsersList domain={d.name} users={d.users} candidates={candidates} onUsers={onUsers} />
    </Modal>
  );
}

/** Who may use a domain: every domain manager, always, and the people a domain manager added — a domain manager edits it. */
function DomainUsersList({ domain, users, candidates, onUsers }: {
  domain: string;
  users: DomainUsers;
  candidates: ServerPerson[];
  onUsers: (u: DomainUsers) => void;
}) {
  const [pick, setPick] = useState('');
  const [busy, setBusy] = useState(false);
  const listed = new Set([...users.always, ...users.added].map((p) => p.userId));
  const choices = candidates.filter((c) => !listed.has(c.userId));
  const run = async (work: () => Promise<DomainUsers>, done: string) => {
    setBusy(true);
    try {
      onUsers(await work());
      setPick('');
      showAlert(done, 'success');
    } catch (e) {
      showAlert(failed(e), 'error');
    } finally {
      setBusy(false);
    }
  };
  const empty = users.always.length === 0 && users.added.length === 0;
  return (
    <section className="sv-users" data-testid="servers-users">
      <h4 className="settings-title">
        <InfoTipHead><span>{t('servers.users.title')}</span><InfoTip text={t('servers.users.sub')} /></InfoTipHead>
      </h4>
      <Card flush>
        <AdminTable compact>
          <tbody>
            {empty && <tr><td colSpan={2} className="settings-hint">{t('servers.users.none')}</td></tr>}
            {users.always.map((p) => (
              <tr key={`a:${p.userId}`}>
                <td><Person userId={p.userId} name={p.name} /></td>
                <td className="admin-table__actions"><Pill>{t('servers.users.always')}</Pill></td>
              </tr>
            ))}
            {users.added.map((p) => (
              <tr key={`u:${p.userId}`}>
                <td>
                  <Person userId={p.userId} name={p.name} />
                  {p.gone && <StatusBadge tone="warning" className="sv-gone">{t('servers.users.gone')}</StatusBadge>}
                </td>
                <td className="admin-table__actions">
                  {users.canEdit && (
                    <Button size="xs" variant="danger" disabled={busy} aria-label={t('servers.users.removeOf', { who: p.userId })}
                      onClick={() => void run(() => removeDomainUser(domain, p.userId), t('servers.users.removed'))}>
                      {t('servers.users.remove')}
                    </Button>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </AdminTable>
      </Card>
      {users.canEdit && (
        <div className="sv-add">
          {choices.length === 0
            ? <p className="settings-hint">{t('servers.users.noCandidates')}</p>
            : (
              <>
                <select className="settings-input" aria-label={t('servers.users.pick')} value={pick} onChange={(e) => setPick(e.target.value)}>
                  <option value="">{t('servers.users.pick')}</option>
                  {choices.map((c) => <option key={c.userId} value={c.userId}>{c.name && c.name !== c.userId ? `${c.name} · ${c.userId}` : c.userId}</option>)}
                </select>
                <Button size="sm" variant="primary" disabled={pick === ''} busy={busy}
                  onClick={() => void run(() => addDomainUser(domain, pick), t('servers.users.added'))}>{t('servers.users.add')}</Button>
              </>
            )}
        </div>
      )}
    </section>
  );
}

const WHY: Record<string, StringKey> = {
  'no-account': 'servers.boxes.whyNoAccount',
  'box-off': 'servers.boxes.whyBoxOff',
  'person-off': 'servers.boxes.whyPersonOff',
};

/**
 * The internal boxes: whether each can be given to a conversation's agent now — the reader's own account on it, its switch —
 * and, to a box manager, every box's switch and every person's. A switch is saved the moment it is pressed: it is a way to
 * stop, not a list change.
 */
function Boxes({ userId }: { userId?: string }) {
  const [state, setState] = useState<BoxesView | null>(null);
  const [fail, setFail] = useState(false);
  const [saving, setSaving] = useState(false);
  useEffect(() => { getBoxes().then(setState, () => setFail(true)); }, []);

  if (fail) return <AdminFormPanel wide><LoadFailed detail={t('servers.boxes.failed')} /></AdminFormPanel>;
  if (state === null || (state.boxes.length === 0 && state.people.length === 0 && state.mine)) return null;

  const flip = async (work: () => Promise<BoxesView>, done: string) => {
    setSaving(true);
    try {
      setState(await work());
      showAlert(done, 'success');
    } catch (e) {
      showAlert(failed(e), 'error');
    } finally {
      setSaving(false);
    }
  };

  return (
    <AdminFormPanel wide data-testid="servers-boxes">
      <h3 className="settings-title">
        <InfoTipHead><span>{t('servers.boxes.title')}</span><InfoTip text={t('servers.boxes.about')} /></InfoTipHead>
      </h3>
      {!state.mine && <Alert tone="warning" compact className="sv-sec">{t('servers.boxes.mineOff')}</Alert>}
      {state.boxes.length > 0 && (
        <Card flush>
          <AdminTable compact>
            <thead>
              <tr>
                <th>{t('servers.col.host')}</th>
                <th>{t('servers.boxes.tier')}</th>
                <th>{t('servers.boxes.account')}</th>
                <th>{t('servers.boxes.usable')}</th>
                <th>{t('servers.boxes.switch')}</th>
                <th>{t('servers.boxes.alwaysAsk')}</th>
              </tr>
            </thead>
            <tbody>
              {state.boxes.map((b) => (
                <tr key={b.host} data-box={b.host}>
                  <td><span className="sv-host">{b.host}</span></td>
                  <td>{b.tier !== null ? <Pill tone={b.tier < 2 ? 'red' : 'neutral'}>{t('servers.tier', { n: b.tier })}</Pill> : '—'}</td>
                  <td>{b.account !== null ? <span className="sv-mono">{b.account}</span> : t('servers.noValue')}</td>
                  <td>
                    {b.usable
                      ? <StatusBadge tone="success">{t('servers.boxes.yes')}</StatusBadge>
                      : <StatusBadge tone="neutral">{t(WHY[b.why ?? ''] ?? 'servers.boxes.no')}</StatusBadge>}
                  </td>
                  <td>
                    {state.canManage
                      ? (
                        <Toggle checked={b.enabled} disabled={saving} aria-label={t('servers.boxes.switchOf', { host: b.host })}
                          onChange={(on) => void flip(() => setBoxSwitch(b.host, on),
                            t(on ? 'servers.boxes.turnedOn' : 'servers.boxes.turnedOff', { host: b.host }))} />
                      )
                      : <StatusBadge tone={b.enabled ? 'success' : 'error'}>{t(b.enabled ? 'servers.boxes.on' : 'servers.boxes.off')}</StatusBadge>}
                  </td>
                  <td className="cell-wrap">
                    <PatternList compact patterns={b.alwaysAsk ?? []} canEdit={state.canManage}
                      label={t('servers.rules.patternOf', { host: b.host })}
                      onAdd={async (p) => setState(await addBoxPattern(b.host, p))}
                      onRemove={async (p) => setState(await removeBoxPattern(b.host, p))} />
                  </td>
                </tr>
              ))}
            </tbody>
          </AdminTable>
        </Card>
      )}
      {state.canManage && state.people.length > 0 && (
        <>
          <h3 className="settings-title">
            <InfoTipHead><span>{t('servers.people.title')}</span><InfoTip text={t('servers.people.about')} /></InfoTipHead>
          </h3>
          <Card flush>
            <AdminTable compact data-testid="servers-people">
              <thead>
                <tr>
                  <th>{t('servers.people.person')}</th>
                  <th>{t('servers.people.switch')}</th>
                  <th>{t('servers.people.changed')}</th>
                </tr>
              </thead>
              <tbody>
                {state.people.map((p) => (
                  <PersonRow key={p.userId} p={p} saving={saving} own={p.userId === userId}
                    onFlip={(on) => void flip(() => setPersonSwitch(p.userId, on),
                      t(on ? 'servers.people.turnedOn' : 'servers.people.turnedOff', { who: p.name ?? p.userId }))} />
                ))}
              </tbody>
            </AdminTable>
          </Card>
        </>
      )}
    </AdminFormPanel>
  );
}

function PersonRow({ p, saving, own, onFlip }: {
  p: BoxesView['people'][number];
  saving: boolean;
  own: boolean;
  onFlip: (on: boolean) => void;
}) {
  const at = p.updatedAt === null ? NaN : Date.parse(p.updatedAt.endsWith('Z') ? p.updatedAt : `${p.updatedAt}Z`);
  return (
    <tr data-person={p.userId}>
      <td><Person userId={p.userId} name={p.name} /></td>
      <td data-tooltip={own ? t('servers.people.own') : undefined}>
        <Toggle checked={p.enabled} disabled={saving || own} aria-label={t('servers.people.switchOf', { who: p.name ?? p.userId })} onChange={onFlip} />
      </td>
      <td>{p.updatedBy === null ? '—' : `${p.updatedBy}${Number.isNaN(at) ? '' : ` · ${formatDateTime(at)}`}`}</td>
    </tr>
  );
}
