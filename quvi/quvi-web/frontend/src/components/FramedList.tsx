import { useCallback, useEffect, useId, useRef, useState } from 'react';
import type { DragEvent, MouseEvent, ReactNode } from 'react';
import { cx } from './cx';
import { FolderMoveMenu, setDragGhost, startMoveDrag } from './ListFolder';
import type { Folder } from './listFolderCore';
import { Pill } from './Pill';

// The narrow layout stacks the list over the panel (framed-list.css): there the list starts folded and folds again on a pick,
// so the panel stands on the first screen.
const NARROW = '(max-width: 900px)';
const narrow = () => typeof window.matchMedia === 'function' && window.matchMedia(NARROW).matches;
const SPRING_OPEN_MS = 600;

/**
 * Whether the list is unfolded, kept in this browser under `navOpenKey` (one key per screen). Narrow screens neither read nor
 * keep it. `pick` folds the list on a narrow screen — call it when a row is picked.
 */
export function useFramedListOpen(navOpenKey?: string) {
  const [open, setOpenState] = useState(() => {
    if (narrow()) return false;
    if (!navOpenKey) return true;
    try {
      return localStorage.getItem(navOpenKey) !== 'false';
    } catch {
      return true;
    }
  });
  const setOpen = useCallback((next: boolean) => {
    setOpenState(next);
    if (!navOpenKey || narrow()) return;
    try {
      localStorage.setItem(navOpenKey, JSON.stringify(next));
    } catch {
      // Not stored: the list still folds on this screen.
    }
  }, [navOpenKey]);
  const pick = useCallback(() => { if (narrow()) setOpenState(false); }, []);
  return { open, setOpen, pick };
}

interface Props {
  /** Names the fold button and the list. */
  title: string;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  searchLabel: string;
  query: string;
  onQuery: (query: string) => void;
  /** Right of the search box — a create button. */
  searchAside?: ReactNode;
  /** Under the search row — a filter. */
  listHead?: ReactNode;
  /** The `FramedNav`. */
  nav: ReactNode;
  /** The `ItemTabs`. */
  tabs?: ReactNode;
  panelId?: string;
  className?: string;
  /** The panel: the shown item, or an `EmptyState` when none is open. */
  children: ReactNode;
}

/**
 * A list folded and unfolded by the button at its top left (search box on top, groups below), a strip of opened items, and the
 * panel drawing one of them. The button stays put: open, the search box stands right of it; folded, the tab strip steps aside.
 */
export function FramedList({ title, open, onOpenChange, searchLabel, query, onQuery, searchAside, listHead, nav, tabs, panelId, className,
  children }: Props) {
  const listId = useId();
  return (
    <div className={cx('framed-list', !open && 'framed-list--closed', className)}>
      <button type="button" className="button button--ghost button--sm button--square framed-list__menu" aria-controls={listId}
        aria-expanded={open} aria-label={title} data-tooltip={title} onClick={() => onOpenChange(!open)}>
        <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" aria-hidden="true">
          <line x1="4" y1="6" x2="20" y2="6" /><line x1="4" y1="12" x2="20" y2="12" /><line x1="4" y1="18" x2="20" y2="18" />
        </svg>
      </button>
      <aside className="framed-list__list" id={listId}>
        <div className="framed-list__search">
          <label className="framed-search">
            <svg className="framed-search__icon" viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" strokeWidth="2"
              strokeLinecap="round" aria-hidden="true"><circle cx="11" cy="11" r="7" /><line x1="16.5" y1="16.5" x2="21" y2="21" /></svg>
            <input type="search" className="framed-search__input" placeholder={searchLabel} aria-label={searchLabel} autoComplete="off"
              value={query} onChange={(ev) => onQuery(ev.target.value)} />
          </label>
          {searchAside}
        </div>
        {listHead}
        {nav}
      </aside>
      <div className="framed-list__main">
        {tabs}
        <div className="framed-list__panel" id={panelId} role="tabpanel">{children}</div>
      </div>
    </div>
  );
}

export type FramedNavMarkTone = 'neutral' | 'success' | 'warning' | 'error' | 'running';

export interface FramedNavItem {
  id: string;
  label: string;
  /** Matched by the search instead of the label (label and description, say). */
  filterText?: string;
  sub?: string;
  /** Turned off — drawn dim. */
  off?: boolean;
  /** Neighbours with the same head gather under one subhead and show their whole label. Pass them in subhead order. */
  head?: string;
  /** The lock icon's name tag — an item that cannot be edited. */
  lock?: string;
  /** A verdict dot before the name; its word is the hover name tag. */
  mark?: { tone: FramedNavMarkTone; label: string };
  /** Kind tags after the name. */
  tags?: { label: string; tone?: 'warning' }[];
}

export interface FramedNavGroup {
  /** Keys the folding and, with `move`, the folder; without it the label does. */
  id?: string;
  label: string;
  items: FramedNavItem[];
  /** Right of the head — a ⋯ `Menu`. */
  actions?: ReactNode;
  /** Stands even when empty (a place to drag into), with `emptyText` in it — except while searching. */
  keep?: boolean;
  emptyText?: string;
  /** Shown as a drop target, for a screen that runs its own drag. */
  drop?: boolean;
}

interface NavProps {
  'aria-label': string;
  groups: FramedNavGroup[];
  active: string | null;
  onPick: (id: string) => void;
  /** The search box's text. While searching, folded groups open and groups with no match hide. */
  query?: string;
  noMatchText: string;
  /** One line above the groups: what an icon at a row's end means. */
  legend?: ReactNode;
  footer?: ReactNode;
  /** Folding owned by the screen (folders kept in the browser, say). Without it the list folds by group and forgets on remount. */
  isOpen?: (group: FramedNavGroup) => boolean;
  onToggleGroup?: (group: FramedNavGroup) => void;
  /** Rows move between folders: dragged onto a group, or picked from the grip's folder list. Group ids are the folder ids. */
  move?: { folders: Folder[]; onMove: (id: string, folderId: string) => void };
}

const groupKey = (g: FramedNavGroup) => g.id ?? g.label;
const matches = (item: FramedNavItem, q: string) => !q || (item.filterText ?? item.label).toLowerCase().includes(q);

/** Neighbours sharing a head, gathered; items without one stand alone. */
function clusters(items: FramedNavItem[]): Array<FramedNavItem | { head: string; items: FramedNavItem[] }> {
  const out: Array<FramedNavItem | { head: string; items: FramedNavItem[] }> = [];
  for (let i = 0; i < items.length;) {
    const head = items[i].head;
    if (head === undefined) { out.push(items[i++]); continue; }
    let j = i;
    while (j < items.length && items[j].head === head) j++;
    out.push({ head, items: items.slice(i, j) });
    i = j;
  }
  return out;
}

function Chevron() {
  return (
    <svg className="framed-nav__chevron" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round"
      strokeLinejoin="round" aria-hidden="true"><polyline points="9 18 15 12 9 6" /></svg>
  );
}

function Lock({ label }: { label: string }) {
  return (
    <span className="framed-nav__lock" role="img" aria-label={label} data-tooltip={label}>
      <svg viewBox="0 0 24 24" width="12" height="12" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"
        aria-hidden="true"><rect x="4" y="11" width="16" height="10" rx="2" /><path d="M8 11V7a4 4 0 0 1 8 0v4" /></svg>
    </span>
  );
}

/** A framed list's groups of rows: each group head folds its rows; the search narrows them. */
export function FramedNav({ groups, active, onPick, query = '', noMatchText, legend, footer, isOpen, onToggleGroup, move, ...rest }: NavProps) {
  const idBase = useId();
  const [shut, setShut] = useState<Set<string>>(new Set());
  const [drag, setDrag] = useState<{ id: string; from: string } | null>(null);
  const [dragging, setDragging] = useState<string | null>(null);
  const [target, setTarget] = useState<string | null>(null);
  const spring = useRef<{ timer?: number; for?: string; ghost?: HTMLElement }>({});

  useEffect(() => () => {
    window.clearTimeout(spring.current.timer);
    spring.current.ghost?.remove();
  }, []);

  const opened = (g: FramedNavGroup) => (isOpen ? isOpen(g) : !shut.has(groupKey(g)));
  const toggle = (g: FramedNavGroup) => {
    if (onToggleGroup) { onToggleGroup(g); return; }
    setShut((prev) => {
      const next = new Set(prev);
      if (next.has(groupKey(g))) next.delete(groupKey(g)); else next.add(groupKey(g));
      return next;
    });
  };

  const endDrag = () => {
    window.clearTimeout(spring.current.timer);
    spring.current.for = undefined;
    spring.current.ghost?.remove();
    spring.current.ghost = undefined;
    setDrag(null);
    setDragging(null);
    setTarget(null);
  };

  const q = query.trim().toLowerCase();
  const shown = groups.map((g) => ({ g, items: g.items.filter((it) => matches(it, q)) }))
    .filter(({ g, items }) => items.length > 0 || (!q && !!g.keep));

  const pick = (ev: MouseEvent<HTMLAnchorElement>, id: string) => {
    ev.preventDefault();
    onPick(id);
  };

  const row = (it: FramedNavItem, groupId: string) => {
    const on = it.id === active;
    const link = (
      <a key={it.id} href="#" data-looks="" data-item={it.id} draggable={move ? true : undefined} aria-current={on ? 'true' : undefined}
        className={cx('framed-nav__item', it.head !== undefined && 'framed-nav__item--under', it.off && 'framed-nav__item--off',
          on && 'framed-nav__item--active', dragging === it.id && 'framed-nav__item--dragging')}
        onClick={(ev) => pick(ev, it.id)}>
        {it.mark && <span className={`framed-nav__mark framed-nav__mark--${it.mark.tone}`} role="img" aria-label={it.mark.label} data-tooltip={it.mark.label} />}
        <span className="framed-nav__name" title={it.label}>{it.label}</span>
        {it.sub && <span className="framed-nav__sub">{it.sub}</span>}
        {it.tags?.map((tag) => <span key={tag.label} className={cx('framed-nav__tag', tag.tone && `framed-nav__tag--${tag.tone}`)}>{tag.label}</span>)}
        {it.lock && <Lock label={it.lock} />}
      </a>
    );
    if (!move) return link;
    return (
      <div key={it.id} className="framed-nav__row" draggable onDragEnd={endDrag}
        onDragStart={(ev: DragEvent<HTMLDivElement>) => {
          startMoveDrag(ev, it.label);
          spring.current.ghost = setDragGhost(ev, it.label);
          setDrag({ id: it.id, from: groupId });
          // Dimmed at once, the browser would take the dimmed row as the drag picture.
          requestAnimationFrame(() => setDragging(it.id));
        }}>
        <FolderMoveMenu place="nav" itemName={it.label} folders={move.folders} current={groupId} onMove={(to) => move.onMove(it.id, to)} />
        {link}
      </div>
    );
  };

  const dropProps = (g: FramedNavGroup) => {
    const id = groupKey(g);
    return move ? {
      onDragOver: (ev: DragEvent<HTMLElement>) => {
        if (!drag) return;
        ev.preventDefault();
        ev.dataTransfer.dropEffect = id === drag.from ? 'none' : 'move';
        if (target !== id) setTarget(id);
        const onHead = ev.target instanceof Element && !!ev.target.closest('.framed-nav__group, .framed-nav__group-row');
        if (onHead && !opened(g)) {
          if (spring.current.for !== id) {
            window.clearTimeout(spring.current.timer);
            spring.current.for = id;
            spring.current.timer = window.setTimeout(() => { if (!opened(g)) toggle(g); }, SPRING_OPEN_MS);
          }
        } else if (spring.current.for !== undefined) {
          window.clearTimeout(spring.current.timer);
          spring.current.for = undefined;
        }
      },
      onDrop: (ev: DragEvent<HTMLElement>) => {
        if (!drag) return;
        ev.preventDefault();
        const { id: itemId, from } = drag;
        endDrag();
        if (id !== from) move.onMove(itemId, id);
      },
    } : {};
  };

  return (
    <nav className="framed-nav" aria-label={rest['aria-label']}
      onDragLeave={(ev) => { if (drag && !(ev.relatedTarget instanceof Node && ev.currentTarget.contains(ev.relatedTarget))) setTarget(null); }}>
      {legend !== undefined && groups.length > 0 && <p className="framed-nav__legend">{legend}</p>}
      {shown.map(({ g, items }, i) => {
        const id = groupKey(g);
        const open = !!q || opened(g);
        const listId = `${idBase}-group-${i}`;
        const head = (
          <button type="button" data-looks="" className="framed-nav__group" aria-expanded={open} aria-controls={listId} onClick={() => toggle(g)}>
            <Chevron />
            <span className="framed-nav__group-name">{g.label}</span>
            <Pill tone="neutral" rounded>{g.items.length}</Pill>
          </button>
        );
        const drop = g.drop || (!!drag && target === id && id !== drag.from);
        return (
          <section key={id} className={cx('framed-nav__section', drop && 'framed-nav__section--drop')} data-group-id={g.id} {...dropProps(g)}>
            {g.actions ? <div className="framed-nav__group-row">{head}{g.actions}</div> : head}
            <div className="framed-nav__nodes" id={listId} hidden={!open}>
              {clusters(g.items).map((c) => {
                if (!('items' in c)) return matches(c, q) ? row(c, id) : null;
                const hits = c.items.filter((it) => matches(it, q));
                // The count is the whole cluster's, as the subhead names all its variants.
                return hits.length > 0 && (
                  <div key={`head-${c.head}`} data-cluster="">
                    <div className="framed-nav__subhead">
                      <span className="framed-nav__subhead-name">{c.head}</span>
                      <span className="framed-nav__subhead-count">{c.items.length}</span>
                    </div>
                    {hits.map((it) => row(it, id))}
                  </div>
                );
              })}
              {!items.length && g.emptyText && <p className="framed-nav__placeholder">{g.emptyText}</p>}
            </div>
          </section>
        );
      })}
      {groups.length > 0 && !shown.length && <p className="settings-hint framed-nav__empty">{noMatchText}</p>}
      {footer}
    </nav>
  );
}
