import type { AnchorHTMLAttributes, HTMLAttributes, ReactNode, TableHTMLAttributes, ThHTMLAttributes } from 'react';
import { t } from '../i18n';
import { cx } from './cx';

interface Props extends TableHTMLAttributes<HTMLTableElement> {
  /** Rows go nowhere; only the buttons inside them act — drops the hand cursor that would promise otherwise. */
  inertRows?: boolean;
  compact?: boolean;
  /** Shadows on the side that can still scroll sideways, for a table that may be wider than its panel. */
  edges?: boolean;
  /** With `edges` on a table that scrolls vertically inside a list: keeps the head cells' ground so rows don't show through. */
  stickyHead?: boolean;
  /** Inside a card or panel: the table scrolls within 20rem instead of taking the whole place. */
  capped?: boolean;
  /** Stands in the wrapper below the table — pass `<AdminTableEmpty />` when there are no rows. */
  empty?: ReactNode;
}

export function AdminTable({ inertRows, compact, edges, stickyHead, capped, empty, className, ...rest }: Props) {
  return (
    <div className="admin-table-wrapper">
      <div className={cx('admin-table-scroll', edges && 'admin-table-scroll--edges', stickyHead && 'admin-table-scroll--sticky-head', capped && 'admin-table-scroll--capped')}>
        <table className={cx('admin-table', inertRows && 'admin-table--inert-rows', compact && 'admin-table--compact', className)}
          {...rest} />
      </div>
      {empty}
    </div>
  );
}

/** A sentence goes into a paragraph; block content (`Loading`, `LoadFailed`, a card) stands as it is. */
export function AdminTableEmpty({ children, className, ...rest }: HTMLAttributes<HTMLDivElement>) {
  return (
    <div className={cx('admin-table-empty', className)} {...rest}>
      {children == null || typeof children === 'string' ? <p>{children ?? t('part.empty')}</p> : children}
    </div>
  );
}

export type SortDir = 'asc' | 'desc';
export interface Sort { col: string; dir: SortDir }

interface SortHeaderProps extends Omit<ThHTMLAttributes<HTMLTableCellElement>, 'onChange'> {
  column: string;
  sort: Sort;
  onSort: (next: Sort) => void;
  /** The direction a first press on this column picks. */
  firstDir?: SortDir;
}

/**
 * A sortable column head. A press on the sorted column flips its direction; on another column it starts at `firstDir`.
 * Only the sorted head carries `aria-sort` — `none` on every other head would be read out for each one.
 */
export function SortHeader({ column, sort, onSort, firstDir = 'asc', className, children, ...rest }: SortHeaderProps) {
  const sorted = sort.col === column;
  const press = () => onSort({ col: column, dir: sorted ? (sort.dir === 'asc' ? 'desc' : 'asc') : firstDir });
  return (
    <th className={className} data-sort={column} data-sort-default={firstDir === 'desc' ? 'desc' : undefined}
      aria-sort={sorted ? (sort.dir === 'desc' ? 'descending' : 'ascending') : undefined} {...rest}>
      <button type="button" data-looks="keeps" className="admin-table__sort" onClick={press}>{children}</button>
    </th>
  );
}

/** A cell that is a real link end to end, so ctrl- and middle-click open a new tab. */
export function RowLinkCell({ wrap, className, children, ...rest }: AnchorHTMLAttributes<HTMLAnchorElement> & { wrap?: boolean }) {
  return (
    <td className={cx('row-link-cell', wrap && 'cell-wrap', className)}>
      <a className="row-link" {...rest}>{children}</a>
    </td>
  );
}

interface ClipProps extends Omit<HTMLAttributes<HTMLElement>, 'title'> {
  text: string | null | undefined;
  /** The hover text; defaults to `text`, `false` puts none. */
  title?: string | false;
  /** `code` when the text itself is a code value, so its ground is clipped with it. */
  as?: 'span' | 'code';
}

/** Text of no fixed length cut to one line, the whole of it in `title`. Nothing for an empty value — the placeholder is the caller's. */
export function Clip({ text, title, as: Tag = 'span', className, ...rest }: ClipProps) {
  if (text == null || text === '') return null;
  const full = title === false ? undefined : (title ?? text);
  return <Tag className={cx('clip', className)} title={full || undefined} {...rest}>{text}</Tag>;
}
