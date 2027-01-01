import type { HTMLAttributes, InputHTMLAttributes, ReactNode, SelectHTMLAttributes } from 'react';
import { t } from '../i18n';
import { cx } from './cx';
import { Icon } from './Icon';

interface Props extends HTMLAttributes<HTMLDivElement> {
  /** The list's total after filtering, shown first in the row; `null` while it loads. Omit for a row without a count. */
  count?: number | null;
  /** Two rows — `AdminFilterRow` children, the lower one `sub`. */
  stacked?: boolean;
}

export function AdminFilters({ count, stacked, className, children, ...rest }: Props) {
  return (
    <div className={cx('admin-filters', stacked && 'admin-filters--stacked', className)} data-looks-in="" {...rest}>
      {count !== undefined && <AdminFilterCount count={count} />}
      {children}
    </div>
  );
}

// The number sits in <strong> inside the translated sentence, so the sentence is split at its hole rather than filled.
export function AdminFilterCount({ count }: { count: number | null }) {
  const [before, after = ''] = t('part.filter.count').split('{count}');
  return (
    <span className="admin-filter-count">
      {before}<strong>{count ?? '—'}</strong>{after}
    </span>
  );
}

export function AdminFilterRow({ sub, className, ...rest }: HTMLAttributes<HTMLDivElement> & { sub?: boolean }) {
  return <div className={cx('admin-filters__row', sub && 'admin-filters__row--sub', className)} {...rest} />;
}

export function AdminFilterEnd({ className, ...rest }: HTMLAttributes<HTMLDivElement>) {
  return <div className={cx('admin-filters__end', className)} {...rest} />;
}

export function AdminFilterActions({ className, ...rest }: HTMLAttributes<HTMLDivElement>) {
  return <div className={cx('admin-filter-actions', className)} {...rest} />;
}

/** A label in front of its control(s), on one line. `htmlFor` names the control the label points at. */
export function AdminFilterGroup({ label, htmlFor, className, children, ...rest }:
  HTMLAttributes<HTMLDivElement> & { label: ReactNode; htmlFor?: string }) {
  return (
    <div className={cx('admin-filter-group', className)} {...rest}>
      <label className="admin-filter-label" htmlFor={htmlFor}>{label}</label>
      {children}
    </div>
  );
}

/** `set` marks a control holding a value other than its default, so the row reads what the list is filtered by. */
export function AdminFilterInput({ set, className, ...rest }: InputHTMLAttributes<HTMLInputElement> & { set?: boolean }) {
  return <input className={cx('admin-filter-input', set && 'admin-filter-input--set', className)} {...rest} />;
}

export function AdminFilterSelect({ set, className, ...rest }: SelectHTMLAttributes<HTMLSelectElement> & { set?: boolean }) {
  return <select className={cx('admin-filter-input', set && 'admin-filter-input--set', className)} {...rest} />;
}

/** The wide search box with a magnifier; it takes the row's spare width. */
export function AdminFilterSearch({ className, placeholder, ...rest }: InputHTMLAttributes<HTMLInputElement>) {
  return (
    <span className="admin-filter-search">
      <Icon name="search" className="admin-filter-search__icon" />
      <input type="search" className={cx('admin-filter-input', className)} placeholder={placeholder ?? t('part.filter.search')}
        aria-label={placeholder ?? t('part.filter.search')} {...rest} />
    </span>
  );
}
