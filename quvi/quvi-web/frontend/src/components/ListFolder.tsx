import { Fragment, useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import type { ButtonHTMLAttributes, DragEvent, HTMLAttributes, KeyboardEvent, ReactNode } from 'react';
import { t } from '../i18n';
import { cx } from './cx';
import { Menu } from './Menu';
import { NO_FOLDER, countAll, groupItems, placeOf, readCollapsed, writeCollapsed, type Folder, type FolderState } from './listFolderCore';

// Hovering a dragged row over a collapsed folder's head opens it, so a place inside it can take the drop.
const SPRING_OPEN_MS = 600;
const LEAVE_MS = 140;

const reducedMotion = () => typeof window.matchMedia === 'function' && window.matchMedia('(prefers-reduced-motion: reduce)').matches;

function Svg({ className, children }: { className?: string; children: ReactNode }) {
  return (
    <svg className={className} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round"
      strokeLinejoin="round" aria-hidden="true">{children}</svg>
  );
}

const FOLDER_PATH = 'M3 7a2 2 0 0 1 2-2h4.17a2 2 0 0 1 1.42.59L12 7h7a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z';

export function FolderIcon({ className }: { className?: string }) {
  return <Svg className={className}><path d={FOLDER_PATH} /></Svg>;
}

function FolderOpenIcon({ className }: { className?: string }) {
  return (
    <Svg className={className}>
      <path d="M3 17V7a2 2 0 0 1 2-2h4.17a2 2 0 0 1 1.42.59L12 7h6a2 2 0 0 1 2 2v1" />
      <path d="M3 17l2.3-5.76A2 2 0 0 1 7.16 10H20a1 1 0 0 1 .95 1.3l-2 6.24A2 2 0 0 1 17.05 19H5a2 2 0 0 1-2-2z" />
    </Svg>
  );
}

/** Outside any folder — an empty tray. */
export function NoFolderIcon({ className }: { className?: string }) {
  return (
    <Svg className={className}>
      <path d="M3 13h5l1.5 2.5h5L16 13h5" />
      <path d="M5.6 5.6A2 2 0 0 1 7.4 5h9.2a2 2 0 0 1 1.8 1.1L21 13v5a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-5z" />
    </Svg>
  );
}

function GripIcon() {
  return (
    <svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
      <circle cx="9" cy="6" r="1.6" /><circle cx="15" cy="6" r="1.6" /><circle cx="9" cy="12" r="1.6" />
      <circle cx="15" cy="12" r="1.6" /><circle cx="9" cy="18" r="1.6" /><circle cx="15" cy="18" r="1.6" />
    </svg>
  );
}

/** The one-line picture under the pointer while a row is dragged — its grip and name, not the whole row. Remove it on drag end. */
export function setDragGhost(ev: DragEvent, name: string): HTMLElement {
  const ghost = document.createElement('div');
  ghost.className = 'list-folder__ghost';
  const grip = ev.currentTarget.querySelector('.list-folder__grip svg, .framed-nav__grip svg');
  if (grip) ghost.appendChild(grip.cloneNode(true));
  const label = document.createElement('span');
  label.textContent = name;
  ghost.appendChild(label);
  document.body.appendChild(ghost);
  ev.dataTransfer.setDragImage(ghost, 14, 16);
  return ghost;
}

/** Starts a move by drag: a drag from a link would otherwise carry the link's address, not the row. */
export function startMoveDrag(ev: DragEvent, name: string) {
  ev.dataTransfer.effectAllowed = 'move';
  ev.dataTransfer.clearData();
  ev.dataTransfer.setData('text/plain', name);
}

/** Collapsed folders kept in this browser under `collapseKey` — one key per list, or two lists share their folding. */
export function useFolderCollapse(collapseKey: string) {
  const [collapsed, setCollapsedSet] = useState(() => readCollapsed(collapseKey));
  const setOpen = useCallback((folderId: string, open: boolean) => {
    setCollapsedSet((prev) => {
      const next = new Set(prev);
      if (open) next.delete(folderId); else next.add(folderId);
      writeCollapsed(collapseKey, next);
      return next;
    });
  }, [collapseKey]);
  return { collapsed, isOpen: (folderId: string) => !collapsed.has(folderId), setOpen };
}

interface MoveMenuProps {
  /** `table` sits in a table row's first cell; `nav` in a framed list's row. */
  place: 'table' | 'nav';
  itemName: string;
  folders: Folder[];
  current: string;
  onMove: (folderId: string) => void;
}

/**
 * The row's grip: a drag handle that, pressed, lists the folders — the keyboard's way to move a row. The list floats over the
 * screen (fixed) because the cell or list it sits in clips what overflows; scrolling closes it, since it does not follow.
 */
export function FolderMoveMenu({ place, itemName, folders, current, onMove }: MoveMenuProps) {
  const [open, setOpen] = useState(false);
  const [at, setAt] = useState<{ top: number; left: number } | null>(null);
  const root = useRef<HTMLDivElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const list = useRef<HTMLDivElement>(null);
  const items = () => Array.from(list.current?.querySelectorAll<HTMLButtonElement>('.menu__item') ?? []);

  const close = (refocus: boolean) => {
    setOpen(false);
    setAt(null);
    if (refocus) trigger.current?.focus();
  };

  useLayoutEffect(() => {
    if (!open || !trigger.current || !list.current) return;
    const r = trigger.current.getBoundingClientRect();
    const { offsetWidth: width, offsetHeight: height } = list.current;
    const below = place === 'nav' || r.bottom + 4 + height <= window.innerHeight || r.top - 4 - height < 0;
    setAt({ top: below ? r.bottom + 4 : r.top - 4 - height, left: Math.min(r.left, window.innerWidth - width - 8) });
    const first = list.current.querySelector<HTMLButtonElement>('.menu__item[aria-checked="true"]') ?? items()[0];
    first?.focus({ preventScroll: true });
  }, [open, place]);

  useEffect(() => {
    if (!open) return;
    const onDown = (ev: MouseEvent) => { if (!root.current?.contains(ev.target as Node)) close(false); };
    const onScroll = (ev: Event) => { if (!list.current?.contains(ev.target as Node)) close(false); };
    document.addEventListener('mousedown', onDown);
    // Armed a frame late: focusing the first item may scroll its box, which must not close the list just opened.
    const armed = requestAnimationFrame(() => window.addEventListener('scroll', onScroll, true));
    return () => {
      document.removeEventListener('mousedown', onDown);
      cancelAnimationFrame(armed);
      window.removeEventListener('scroll', onScroll, true);
    };
  }, [open]);

  const onKeyDown = (ev: KeyboardEvent<HTMLDivElement>) => {
    if (ev.key === 'Escape' && open) {
      ev.preventDefault();
      ev.stopPropagation();
      close(true);
      return;
    }
    const nodes = items();
    const i = nodes.indexOf(document.activeElement as HTMLButtonElement);
    if (i < 0) return;
    const to = ev.key === 'ArrowDown' ? i + 1 : ev.key === 'ArrowUp' ? i - 1 : ev.key === 'Home' ? 0 : ev.key === 'End' ? nodes.length - 1 : null;
    if (to === null) return;
    ev.preventDefault();
    nodes[(to + nodes.length) % nodes.length]?.focus();
  };

  const table = place === 'table';
  const item = (folderId: string, name: string, icon: ReactNode) => (
    <button key={folderId || '-'} type="button" className="menu__item" role="menuitemradio" aria-checked={current === folderId}
      onClick={() => { close(true); onMove(folderId); }}>
      {table && icon}<span>{name}</span>
    </button>
  );
  return (
    <div ref={root} className={cx('menu', table ? 'list-folder__menu' : 'framed-nav__move')} onKeyDown={onKeyDown}>
      <button ref={trigger} type="button" className={cx(table ? 'list-folder__grip' : 'framed-nav__grip', 'menu__trigger')}
        aria-haspopup="menu" aria-expanded={open} aria-label={t('part.listFolder.moveTitle', { name: itemName })}
        title={t('part.listFolder.gripHint')} onClick={() => (open ? close(false) : setOpen(true))}>
        <GripIcon />
      </button>
      <div ref={list} role="menu" hidden={!open} className="menu__list list-folder__floating"
        style={at ? { top: at.top, left: at.left } : { visibility: 'hidden' }}>
        <div className="list-folder__menu-title">{t('part.listFolder.moveTo')}</div>
        {folders.map((f) => item(f.id, f.name, <FolderIcon />))}
        {item(NO_FOLDER, t('part.listFolder.none'), <NoFolderIcon />)}
      </div>
    </div>
  );
}

/** [New folder] in the filter row. */
export function ListFolderNewButton({ className, children, ...rest }: ButtonHTMLAttributes<HTMLButtonElement>) {
  return (
    <button type="button" className={cx('button button--dark button--sm list-folder__new', className)} {...rest}>
      <Svg><path d={FOLDER_PATH} /><path d="M12 11v5M9.5 13.5h5" /></Svg>
      {children ?? t('part.listFolder.new')}
    </button>
  );
}

/** Put on the table when its rows carry grips — the first column steps in by the grip's room. */
export function listFolderTableClass(state: FolderState, readOnly = false): string | undefined {
  return !readOnly && state.folders.length > 0 ? 'list-folder-table' : undefined;
}

interface HeadProps extends Omit<HTMLAttributes<HTMLTableRowElement>, 'onToggle'> {
  folderId: string;
  name: string;
  count: number;
  open: boolean;
  onToggle: () => void;
  colSpan: number;
  /** Without these the head only folds — the reader cannot change folders, or this is the "No folder" group. */
  onRename?: () => void;
  onDelete?: () => void;
  /** A dragged row would land in this folder. */
  drop?: boolean;
  /** The count just changed. */
  bump?: boolean;
}

export function ListFolderHead({ folderId, name, count, open, onToggle, colSpan, onRename, onDelete, drop, bump, className, ...rest }: HeadProps) {
  const none = folderId === NO_FOLDER;
  return (
    <tr className={cx('list-folder__head', drop && 'list-folder__head--drop', className)} data-folder-head={folderId} {...rest}>
      <th colSpan={colSpan} scope="colgroup">
        <div className="list-folder__head-inner">
          <button type="button" data-looks="keeps" className="list-folder__toggle" aria-expanded={open} onClick={onToggle}>
            <svg className="list-folder__chevron" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round"
              strokeLinejoin="round" aria-hidden="true"><polyline points="9 18 15 12 9 6" /></svg>
            {none
              ? <NoFolderIcon className="list-folder__icon list-folder__icon--none" />
              : <><FolderIcon className="list-folder__icon list-folder__icon--closed" /><FolderOpenIcon className="list-folder__icon list-folder__icon--open" /></>}
            <span className="list-folder__name">{name}</span>
            <span className={cx('list-folder__count', bump && 'list-folder__count--bump')}>{count}</span>
          </button>
          {!none && (onRename || onDelete) && (
            <Menu size="xs" className="list-folder__more" items={[
              ...(onRename ? [{ label: t('part.listFolder.rename'), onSelect: onRename }] : []),
              ...(onDelete ? [{ label: t('part.delete'), onSelect: onDelete, danger: true }] : []),
            ]} />
          )}
        </div>
      </th>
    </tr>
  );
}

interface PlaceholderProps extends HTMLAttributes<HTMLTableRowElement> {
  /** The "No folder" group's place: dropping takes a row out of its folder. */
  outside?: boolean;
  colSpan: number;
  drop?: boolean;
}

/** An opened empty folder's line — the place to drop must show. */
export function ListFolderPlaceholder({ outside, colSpan, drop, className, ...rest }: PlaceholderProps) {
  return (
    <tr className={cx('list-folder__placeholder', drop && 'list-folder__placeholder--drop', className)} {...rest}>
      <td colSpan={colSpan}>
        <div className="list-folder__placeholder-box">{t(outside ? 'part.listFolder.dropOut' : 'part.listFolder.dropHere')}</div>
      </td>
    </tr>
  );
}

type RowAttrs = HTMLAttributes<HTMLTableRowElement> & { 'data-folder-group'?: string };
type DropAttrs = Pick<HTMLAttributes<HTMLTableRowElement>, 'onDragOver' | 'onDragLeave' | 'onDrop'>;

export interface ListFolderRowKit {
  /** Spread on the item's first row. */
  rowProps: RowAttrs;
  /** Further rows of the same item (an item drawn as several rows): they fold and take drops with it. */
  subRowProps: RowAttrs;
  /** Put first inside the first cell; null when rows cannot move. */
  grip: ReactNode;
}

interface RowsProps<T> {
  items: T[];
  idOf: (item: T) => string;
  nameOf: (item: T) => string;
  folders: FolderState;
  /** Draw the move at once; revert by passing the old placement back if saving fails. */
  onMove: (id: string, folderId: string) => void;
  renderRow: (item: T, kit: ListFolderRowKit) => ReactNode;
  colSpan: number;
  collapseKey: string;
  /** A filter is on: a folder nothing matched does not stand, nor an empty one. */
  filtered?: boolean;
  /** Paged list: every page's items, sorted with `arrange` before the page was cut. Counts come from it. */
  all?: T[];
  /** Paged list whose server counts each folder over the whole list (folder id → count, `NO_FOLDER` for the rest): used in place of `all`. */
  counts?: Record<string, number>;
  /** Paged list: this is the first page — empty folders stand there, the only place to drop into them. */
  first?: boolean;
  /** Folds only — no grips, drags or folder menu. */
  readOnly?: boolean;
  onRename?: (folder: Folder) => void;
  onDelete?: (folder: Folder) => void;
}

// A pointer crossing the text and icons inside one row fires leave after leave, at times with no relatedTarget — clearing at
// once makes the highlight flicker, so it clears a moment later unless a dragover comes back first.
const LEAVE_GRACE_MS = 80;

// Drags that start on a control (switch, input, another button) do not move the row; links are part of the row and do.
const startsOnControl = (target: EventTarget) => target instanceof Element
  && !!target.closest('input, select, textarea, label, .toggle, button:not(.list-folder__grip)');

/**
 * The tbody content of a table grouped into folders. Without folders it is just the rows. Collapsed folders keep their rows,
 * hidden with `visibility: collapse` — taking rows out makes the table re-measure and the columns jump.
 */
export function ListFolderRows<T>({ items, idOf, nameOf, folders, onMove, renderRow, colSpan, collapseKey, filtered = false, all, counts: given, first,
  readOnly = false, onRename, onDelete }: RowsProps<T>) {
  const { collapsed, setOpen } = useFolderCollapse(collapseKey);
  const [drag, setDrag] = useState<{ id: string; from: string } | null>(null);
  const [dragging, setDragging] = useState<string | null>(null);
  const [target, setTarget] = useState<string | null>(null);
  const [motion, setMotion] = useState<{ enter?: string; leave?: string; moved?: string; bump?: string }>({});
  const timers = useRef<{ spring?: number; springFor?: string; leave?: number; ghost?: HTMLElement }>({});
  const motions = useRef(new Set<number>());

  useEffect(() => () => {
    motions.current.forEach((id) => window.clearTimeout(id));
    window.clearTimeout(timers.current.spring);
    window.clearTimeout(timers.current.leave);
    timers.current.ghost?.remove();
  }, []);

  const animate = (key: 'enter' | 'moved' | 'bump', value: string, ms: number) => {
    if (reducedMotion()) return;
    setMotion((m) => ({ ...m, [key]: value }));
    const id = window.setTimeout(() => {
      motions.current.delete(id);
      setMotion((m) => (m[key] === value ? { ...m, [key]: undefined } : m));
    }, ms);
    motions.current.add(id);
  };

  const open = (folderId: string) => {
    if (!collapsed.has(folderId)) return;
    setOpen(folderId, true);
    animate('enter', folderId, 420);
  };

  // Rows leave first and then fold — folding at once makes the rows below jump.
  const close = (folderId: string) => {
    if (reducedMotion()) { setOpen(folderId, false); return; }
    setMotion((m) => ({ ...m, leave: folderId }));
    window.setTimeout(() => {
      setOpen(folderId, false);
      setMotion((m) => (m.leave === folderId ? { ...m, leave: undefined } : m));
    }, LEAVE_MS);
  };

  const move = (id: string, folderId: string) => {
    if (placeOf(folders, id) === folderId) return;
    if (collapsed.has(folderId)) open(folderId);
    animate('moved', id, 1200);
    animate('bump', folderId, 360);
    onMove(id, folderId);
  };

  const endDrag = () => {
    window.clearTimeout(timers.current.spring);
    window.clearTimeout(timers.current.leave);
    timers.current.springFor = undefined;
    timers.current.ghost?.remove();
    timers.current.ghost = undefined;
    setDrag(null);
    setDragging(null);
    setTarget(null);
  };

  const dropProps = (group: string, head = false): DropAttrs => readOnly ? {} : {
    onDragOver: (ev) => {
      if (!drag) return;
      ev.preventDefault();
      window.clearTimeout(timers.current.leave);
      ev.dataTransfer.dropEffect = group === drag.from ? 'none' : 'move';
      if (target !== group) setTarget(group);
      if (head && collapsed.has(group)) {
        if (timers.current.springFor !== group) {
          window.clearTimeout(timers.current.spring);
          timers.current.springFor = group;
          timers.current.spring = window.setTimeout(() => open(group), SPRING_OPEN_MS);
        }
      } else if (timers.current.springFor !== undefined) {
        window.clearTimeout(timers.current.spring);
        timers.current.springFor = undefined;
      }
    },
    onDragLeave: (ev) => {
      if (!drag || (ev.relatedTarget instanceof Node && ev.currentTarget.parentElement?.contains(ev.relatedTarget))) return;
      window.clearTimeout(timers.current.leave);
      timers.current.leave = window.setTimeout(() => setTarget(null), LEAVE_GRACE_MS);
    },
    onDrop: (ev) => {
      if (!drag) return;
      ev.preventDefault();
      const { id, from } = drag;
      endDrag();
      if (group !== from) move(id, group);
    },
  };

  const plain: ListFolderRowKit = { rowProps: {}, subRowProps: {}, grip: null };
  if (!folders.folders.length) return <>{items.map((item) => renderRow(item, plain))}</>;

  const counts = given ?? (all ? countAll(folders, all, idOf) : undefined);
  // An empty folder stands when no filter is on and the list is not paged or this is its first page; "No folder" always stands.
  const emptyStands = (g: { id: string }) => !filtered && (!counts || (!!first && !counts[g.id]));
  const groups = groupItems(folders, items, idOf, false, t('part.listFolder.none'), counts)
    .filter((g) => g.rows.length > 0 || g.id === NO_FOLDER || emptyStands(g));
  const lit = (group: string) => !!drag && target === group && group !== drag.from;

  return (
    <>
      {groups.map((g) => {
        const shut = collapsed.has(g.id);
        const folder = folders.folders.find((f) => f.id === g.id);
        const groupClass = (kind: 'row' | 'placeholder') => cx(
          shut && 'list-folder--collapsed',
          motion.enter === g.id && `list-folder__${kind}--enter`,
          motion.leave === g.id && `list-folder__${kind}--leave`,
          lit(g.id) && `list-folder__${kind}--drop`);
        return (
          <Fragment key={g.id || '-'}>
            <ListFolderHead {...dropProps(g.id, true)} folderId={g.id} name={g.name} count={g.count} open={!shut && motion.leave !== g.id} colSpan={colSpan}
              onToggle={() => (shut ? open(g.id) : close(g.id))} drop={lit(g.id)} bump={motion.bump === g.id}
              onRename={!readOnly && folder && onRename ? () => onRename(folder) : undefined}
              onDelete={!readOnly && folder && onDelete ? () => onDelete(folder) : undefined} />
            {g.rows.length
              ? g.rows.map((item) => {
                const id = idOf(item);
                const sub: RowAttrs = { className: groupClass('row'), 'data-folder-group': g.id, ...dropProps(g.id) };
                if (readOnly) return renderRow(item, { rowProps: sub, subRowProps: sub, grip: null });
                const rowProps: RowAttrs = {
                  ...sub,
                  className: cx('list-folder__row', sub.className, dragging === id && 'list-folder__row--dragging', motion.moved === id && 'list-folder__row--moved'),
                  draggable: true,
                  onDragStart: (ev) => {
                    if (ev.target !== ev.currentTarget && startsOnControl(ev.target)) { ev.preventDefault(); return; }
                    startMoveDrag(ev, nameOf(item) || id);
                    timers.current.ghost = setDragGhost(ev, nameOf(item));
                    setDrag({ id, from: g.id });
                    // Dimmed at once, the browser would take the dimmed row as the drag picture.
                    requestAnimationFrame(() => setDragging(id));
                  },
                  onDragEnd: endDrag,
                };
                const grip = <FolderMoveMenu place="table" itemName={nameOf(item)} folders={folders.folders} current={g.id} onMove={(to) => move(id, to)} />;
                return renderRow(item, { rowProps, subRowProps: sub, grip });
              })
              : emptyStands(g) && !readOnly && (
                <ListFolderPlaceholder outside={g.id === NO_FOLDER} colSpan={colSpan} drop={lit(g.id)} className={groupClass('placeholder')}
                  data-folder-group={g.id} {...dropProps(g.id)} />
              )}
          </Fragment>
        );
      })}
    </>
  );
}
