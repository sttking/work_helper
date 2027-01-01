import { useEffect, useRef, useState } from 'react';
import type { DragEvent, KeyboardEvent } from 'react';
import { appPath, RECENT_APP_COUNTS, type ListedApp, type RailApp, type RecentAppCount } from '../apps';
import { AppIcon } from '../components/AppIcon';
import { Icon } from '../components/Icon';
import { Menu } from '../components/Menu';
import { startMoveDrag } from '../components/ListFolder';
import { cx } from '../components/cx';
import { t } from '../i18n';

interface Props {
  path: string;
  apps: RailApp[];
  /** `apps` is not all of them, and the server is being asked again. */
  unread: boolean;
  /** How many recent apps the person wants; 0 keeps the group's title, or there would be no way back to them here. */
  recentApps: number;
  /** The person's pins in the order they stand here, top first. */
  onOrder: (appIds: string[]) => void;
  onRecentApps: (count: RecentAppCount) => void;
}

interface Drop { id: string; after: boolean }

// A finger that stays this long takes the pin; one that slides sooner scrolls the sidebar.
const HOLD_MS = 400;
const HOLD_SLACK_PX = 8;

function changedSinceOpened(app: Pick<ListedApp, 'changedAt' | 'openedAt'>): boolean {
  if (!app.changedAt) return false;
  return !app.openedAt || Date.parse(app.changedAt) > Date.parse(app.openedAt);
}

/**
 * The App rows of the sidebar (QAP-C7): the app of the first screen, then the pinned and the recent ones under their titles. The
 * server says which stand and where. A person moves only their pins — by dragging a row, with a finger after holding it, or with Alt and
 * an arrow on it; an app picked from the market stands among them but is no pin, so it does not move.
 */
export function RailApps({ path, apps, unread, recentApps, onOrder, onRecentApps }: Props) {
  const [dragged, setDragged] = useState<string | null>(null);
  const [drop, setDrop] = useState<Drop | null>(null);
  const [said, setSaid] = useState('');
  const first = apps.filter((a) => a.place === 'first');
  const pinned = apps.filter((a) => a.place === 'pinned');
  const recent = apps.filter((a) => a.place === 'recent');
  const pins = pinned.filter((a) => a.pinned).map((a) => a.id);
  const movable = (a: RailApp) => a.place === 'pinned' && a.pinned && pins.length > 1;

  function move(app: RailApp, to: number) {
    if (to < 0 || to >= pins.length || pins[to] === app.id) return;
    const next = pins.filter((id) => id !== app.id);
    next.splice(to, 0, app.id);
    setSaid(t('shell.apps.moved', { name: app.name, n: to + 1 }));
    onOrder(next);
  }

  function place(id: string | null, at: Drop | null) {
    const app = pinned.find((a) => a.id === id);
    if (app && at && at.id !== app.id) move(app, pins.filter((pin) => pin !== app.id).indexOf(at.id) + (at.after ? 1 : 0));
    setDragged(null);
    setDrop(null);
  }

  const group = useRef<HTMLDivElement>(null);
  const placeNow = useRef(place);
  placeNow.current = place;
  const grouped = pinned.length > 0;
  // A browser gives no drag events for a finger, and React's touch listeners cannot stop the scrolling.
  useEffect(() => {
    const el = group.current;
    if (!el) return;
    let held: { row: HTMLElement; id: string; x: number; y: number; taken: boolean; at: Drop | null; timer: number } | null = null;
    const letGo = () => {
      if (!held) return;
      window.clearTimeout(held.timer);
      held.row.draggable = true;
      held = null;
    };
    const cancel = () => { if (held?.taken) placeNow.current(null, null); letGo(); };
    const start = (e: TouchEvent) => {
      cancel();
      const row = (e.target as Element).closest<HTMLElement>('a[data-pin]');
      if (!row || e.touches.length > 1) return;
      const mine = { row, id: row.dataset.pin!, x: e.touches[0].clientX, y: e.touches[0].clientY, taken: false, at: null, timer: 0 };
      // Or the browser's own long press drags the link away under the finger.
      row.draggable = false;
      mine.timer = window.setTimeout(() => { mine.taken = true; setDragged(mine.id); }, HOLD_MS);
      held = mine;
    };
    const slide = (e: TouchEvent) => {
      if (!held) return;
      const { clientX, clientY } = e.touches[0];
      if (!held.taken) {
        if (Math.hypot(clientX - held.x, clientY - held.y) > HOLD_SLACK_PX) letGo();
        return;
      }
      e.preventDefault();
      const under = document.elementFromPoint(clientX, clientY)?.closest<HTMLElement>('a[data-pin]');
      if (!under) return;
      const box = under.getBoundingClientRect();
      held.at = { id: under.dataset.pin!, after: clientY > box.top + box.height / 2 };
      setDrop(held.at);
    };
    const end = (e: TouchEvent) => {
      if (held?.taken) {
        // No click follows: the row was moved, not opened.
        e.preventDefault();
        placeNow.current(held.id, held.at);
      }
      letGo();
    };
    const menu = (e: Event) => { if (held) e.preventDefault(); };
    el.addEventListener('touchstart', start, { passive: true });
    el.addEventListener('touchmove', slide, { passive: false });
    el.addEventListener('touchend', end);
    el.addEventListener('touchcancel', cancel);
    el.addEventListener('contextmenu', menu);
    return () => {
      letGo();
      el.removeEventListener('touchstart', start);
      el.removeEventListener('touchmove', slide);
      el.removeEventListener('touchend', end);
      el.removeEventListener('touchcancel', cancel);
      el.removeEventListener('contextmenu', menu);
    };
  }, [grouped]);

  function over(e: DragEvent<HTMLElement>, app: RailApp) {
    if (dragged === null || !movable(app)) return;
    e.preventDefault();
    e.dataTransfer.dropEffect = 'move';
    const box = e.currentTarget.getBoundingClientRect();
    const after = e.clientY > box.top + box.height / 2;
    if (drop?.id !== app.id || drop.after !== after) setDrop({ id: app.id, after });
  }

  function dropped(e: DragEvent<HTMLElement>) {
    e.preventDefault();
    place(dragged, drop);
  }

  function key(e: KeyboardEvent<HTMLElement>, app: RailApp) {
    if (!e.altKey || (e.key !== 'ArrowUp' && e.key !== 'ArrowDown')) return;
    e.preventDefault();
    move(app, pins.indexOf(app.id) + (e.key === 'ArrowUp' ? -1 : 1));
  }

  const row = (a: RailApp) => {
    const href = appPath(a.id);
    const on = path === href;
    const isFirst = a.place === 'first';
    const moves = movable(a);
    const title = [a.name, isFirst && t('shell.apps.first'), moves && t('shell.apps.move')].filter(Boolean).join(' · ');
    return (
      <a key={a.id} href={href} title={title} aria-current={on ? 'page' : undefined}
        className={cx('gnb-item', on && 'is-active', dragged === a.id && 'is-dragged',
          drop?.id === a.id && dragged !== a.id && (drop.after ? 'is-drop-after' : 'is-drop-before'))}
        draggable={moves} data-pin={moves ? a.id : undefined} aria-keyshortcuts={moves ? 'Alt+ArrowUp Alt+ArrowDown' : undefined}
        onKeyDown={moves ? (e) => key(e, a) : undefined}
        onDragStart={moves ? (e) => { startMoveDrag(e, a.name); setDragged(a.id); } : undefined}
        onDragOver={(e) => over(e, a)} onDrop={dropped}
        onDragEnd={() => { setDragged(null); setDrop(null); }}>
        <span className="gnb-item-icon">
          <AppIcon icon={a.icon} name={a.name} size="sm" />
          {!on && changedSinceOpened(a) && (
            <span className="gnb-badge gnb-badge--dot" role="img" aria-label={t('shell.app.changed')} data-testid={`rail-app-dot-${a.id}`} />
          )}
        </span>
        <span className="gnb-item-text">{a.name}</span>
        {isFirst && <span className="gnb-item-mark" data-testid="rail-first-app"><Icon name="home" size="sm" label={t('shell.apps.first')} /></span>}
      </a>
    );
  };

  return (
    <>
      {first.map(row)}
      {grouped && (
        <div ref={group} className="gnb-group" role="group" aria-labelledby="gnbPinned" data-testid="rail-pinned">
          <div className="gnb-group__head"><h2 className="gnb-group__title" id="gnbPinned">{t('shell.apps.pinned')}</h2></div>
          {pinned.map(row)}
        </div>
      )}
      {(recent.length > 0 || recentApps === 0) && (
        <div className={cx('gnb-group', recent.length === 0 && 'is-empty')} role="group" aria-labelledby="gnbRecent" data-testid="rail-recent">
          <div className="gnb-group__head">
            <h2 className="gnb-group__title" id="gnbRecent">{t('shell.apps.recent')}</h2>
            <Menu icon="more" label={t('shell.apps.recent.count')} size="xs" items={RECENT_APP_COUNTS.map((n) => ({
              label: n === 0 ? t('shell.apps.recent.none') : t('shell.apps.recent.n', { n }),
              checked: n === recentApps, testId: `rail-recent-${n}`, onSelect: () => onRecentApps(n),
            }))} />
          </div>
          {recent.map(row)}
        </div>
      )}
      {unread && (
        <div className="gnb-item gnb-item--quiet gnb-item--still" role="status" title={t('shell.apps.unread')} data-testid="rail-apps-unread">
          <span className="gnb-item-icon"><span className="spinner spinner--sm" aria-hidden="true" /></span>
          <span className="gnb-item-text">{t('shell.apps.unread')}</span>
        </div>
      )}
      <span className="visually-hidden" role="status">{said}</span>
    </>
  );
}
