import type { AnchorHTMLAttributes, HTMLAttributes, InputHTMLAttributes, ReactNode } from 'react';
import { t } from '../i18n';
import { cx } from './cx';

interface Props extends HTMLAttributes<HTMLDivElement> {
  /** No navigator — the detail takes the whole width. */
  single?: boolean;
  /** Narrow screens show one step at a time, list then detail; `detail` says the detail step is on. */
  steps?: boolean;
  detail?: boolean;
}

/** Navigator on the left, the one opened thing on the right; each scrolls on its own. What is open lives in the address. */
export function Explorer({ single, steps, detail, className, ...rest }: Props) {
  return <div className={cx('explorer', single && 'explorer--single', steps && 'explorer--steps', detail && 'explorer--detail', className)} {...rest} />;
}

/** The way back to the list on a narrow `steps` explorer; drawn only there. */
export function ExplorerBack({ className, ...rest }: AnchorHTMLAttributes<HTMLAnchorElement>) {
  return <a className={cx('explorer__back', className)} {...rest} />;
}

interface NavProps extends HTMLAttributes<HTMLElement> {
  /** Above the list: the search box, a picker. */
  head?: ReactNode;
}

export function ExplorerNav({ head, className, children, ...rest }: NavProps) {
  return (
    <nav className={cx('explorer__nav', className)} {...rest}>
      {head !== undefined && <div className="explorer__nav-head">{head}</div>}
      <div className="explorer__list">{children}</div>
    </nav>
  );
}

export function ExplorerSearch({ className, ...rest }: InputHTMLAttributes<HTMLInputElement>) {
  return <input type="search" autoComplete="off" className={cx('explorer__search', className)} {...rest} />;
}

interface TopProps extends AnchorHTMLAttributes<HTMLAnchorElement> {
  icon?: ReactNode;
  active?: boolean;
}

/** The list's first line — the address with nothing opened. */
export function ExplorerTop({ icon, active, className, children, ...rest }: TopProps) {
  return (
    <a className={cx('explorer__top', active && 'explorer__item--active', className)} aria-current={active ? 'page' : undefined} {...rest}>
      {icon}{children}
    </a>
  );
}

interface GroupProps extends Omit<HTMLAttributes<HTMLDivElement>, 'children'> {
  label: ReactNode;
  icon?: ReactNode;
  count?: ReactNode;
  /** The group has a list page of its own — the label opens it. */
  href?: string;
  active?: boolean;
  /** Draws a + at the row's end; `addLabel` names it. */
  onAdd?: () => void;
  addLabel?: string;
}

export function ExplorerGroup({ label, icon, count, href, active, onAdd, addLabel, className, ...rest }: GroupProps) {
  const text = count === undefined ? label : <>{label} · {count}</>;
  return (
    <div className={cx('explorer__group', className)} {...rest}>
      {icon}
      {href === undefined
        ? <span>{text}</span>
        : <a className={cx('explorer__group-link', active && 'explorer__group-link--active')} href={href} aria-current={active ? 'page' : undefined}>{text}</a>}
      {onAdd && (
        <button type="button" className="button button--ghost button--xs explorer__group-add" aria-label={addLabel} data-tooltip={addLabel}
          onClick={onAdd}>+</button>
      )}
    </div>
  );
}

/**
 * Identifiers often share a head and differ at the end (`…_2023`/`…_2024`). With `tail`, a name longer than twice that many
 * characters is cut in the middle so its last `tail` characters always show; sentences keep the plain end ellipsis.
 */
export function ExplorerItemName({ name, tail }: { name: string; tail?: number }) {
  const chars = Array.from(name);
  if (tail === undefined || chars.length <= tail * 2) return <span className="explorer__item-name">{name}</span>;
  return (
    <span className="explorer__item-name explorer__item-name--split">
      <span className="explorer__item-name-head">{chars.slice(0, -tail).join('')}</span>
      <span className="explorer__item-name-tail">{chars.slice(-tail).join('')}</span>
    </span>
  );
}

interface ItemProps extends AnchorHTMLAttributes<HTMLAnchorElement> {
  name: string;
  icon?: ReactNode;
  /** See `ExplorerItemName`. */
  tail?: number;
  meta?: ReactNode;
  /** Short meta (a number) keeps its width; only the name shrinks. */
  metaCount?: boolean;
  /** A check found something here; what, the page says. `flagLabel` names it for a screen reader. */
  flag?: 'error' | 'warn';
  flagLabel?: string;
  active?: boolean;
  /** Under a parent. */
  child?: boolean;
  /** Exists but is not used — dimmed, not hidden. */
  muted?: boolean;
}

export function ExplorerItem({ name, icon, tail, meta, metaCount, flag, flagLabel, active, child, muted, className, ...rest }: ItemProps) {
  return (
    <a className={cx('explorer__item', active && 'explorer__item--active', child && 'explorer__item--child', muted && 'explorer__item--muted', className)}
      aria-current={active ? 'page' : undefined} {...rest}>
      {icon}
      <ExplorerItemName name={name} tail={tail} />
      {flag && <span className={`explorer__item-flag explorer__item-flag--${flag}`} role="img" aria-label={flagLabel} />}
      {meta !== undefined && meta !== null && <span className={cx('explorer__item-meta', metaCount && 'explorer__item-meta--count')}>{meta}</span>}
    </a>
  );
}

interface BranchProps {
  /** The parent's name, for the toggle's label. */
  name: string;
  expanded: boolean;
  onToggle: () => void;
  /** The parent's `ExplorerItem`. Its children follow the branch as siblings, `child` set. */
  children: ReactNode;
}

/** A parent line: the button in front opens or closes its children, the link opens its page. */
export function ExplorerBranch({ name, expanded, onToggle, children }: BranchProps) {
  return (
    <div className="explorer__branch">
      <button type="button" data-looks="keeps" className="explorer__toggle" aria-expanded={expanded}
        aria-label={t(expanded ? 'part.explorer.collapse' : 'part.explorer.expand', { name })} onClick={onToggle} />
      {children}
    </div>
  );
}

// A section, not web_quvi's <main>: the shell already has the page's one <main>.
export function ExplorerDetail({ className, children, ...rest }: HTMLAttributes<HTMLElement>) {
  return (
    <section className={cx('explorer__detail', className)} {...rest}>
      <div className="explorer__detail-inner">{children}</div>
    </section>
  );
}
