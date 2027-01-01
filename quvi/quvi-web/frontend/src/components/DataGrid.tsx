import type { CSSProperties, HTMLAttributes, ReactNode } from 'react';
import { cx } from './cx';

interface Props extends HTMLAttributes<HTMLDivElement> {
  /** `grid-template-columns` shared by the head and every row. Or leave it out and put a class of the screen's own on both. */
  columns?: string;
}

/** A list drawn with div + grid, for rows a `<tr>` cannot be (the whole row an anchor, an accordion opening inside it). */
export function DataGrid({ columns, style, className, ...rest }: Props) {
  const merged = columns ? { ...style, '--data-grid-columns': columns } as CSSProperties : style;
  return <div className={cx('data-grid', className)} style={merged} {...rest} />;
}

export function DataGridHeader({ className, ...rest }: HTMLAttributes<HTMLDivElement>) {
  return <div className={cx('data-grid__header', className)} {...rest} />;
}

/** A string is set as head text; anything else (a pick-all checkbox) stands as it is. */
export function DataGridHeaderCell({ center, className, children, ...rest }: HTMLAttributes<HTMLDivElement> & { center?: boolean }) {
  return (
    <div className={cx('data-grid__header-cell', center && 'data-grid__cell--center', className)} {...rest}>
      {typeof children === 'string' ? <span className="data-grid__header-text">{children}</span> : children}
    </div>
  );
}

interface RowProps extends HTMLAttributes<HTMLDivElement> {
  /** Stripes by position; the caller counts, since filtered-out rows must not break the stripe. */
  even?: boolean;
  selected?: boolean;
  /** Class of the cell grid — the screen's own `grid-template-columns` class goes here. */
  innerClassName?: string;
  /** What opens under the cells inside the same row (an accordion). */
  detail?: ReactNode;
}

export function DataGridRow({ even, selected, innerClassName, detail, className, children, ...rest }: RowProps) {
  return (
    <div className={cx('data-grid__row', selected && 'data-grid__row--selected', className)}
      data-even={even === undefined ? undefined : String(even)} {...rest}>
      <div className={cx('data-grid__row-inner', innerClassName)}>{children}</div>
      {detail}
    </div>
  );
}

interface CellProps extends HTMLAttributes<HTMLDivElement> {
  /** `center` both ways; `middle` only vertically, so left-aligned text sits level with a multi-line neighbour. */
  align?: 'center' | 'middle';
}

export function DataGridCell({ align, className, ...rest }: CellProps) {
  return <div className={cx('data-grid__cell', align && `data-grid__cell--${align}`, className)} {...rest} />;
}

export function DataGridEmpty({ className, ...rest }: HTMLAttributes<HTMLDivElement>) {
  return <div className={cx('data-grid__empty', className)} {...rest} />;
}
