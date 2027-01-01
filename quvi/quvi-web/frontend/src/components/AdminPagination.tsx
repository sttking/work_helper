import type { HTMLAttributes, ReactNode } from 'react';
import { t } from '../i18n';
import { cx } from './cx';

interface Props extends Omit<HTMLAttributes<HTMLElement>, 'onChange'> {
  /** 1-based. */
  page: number;
  pageCount: number;
  onPage: (page: number) => void;
  /** [Prev] n / N [Next] instead of page numbers — a list whose pages are read from the server one at a time. */
  steps?: boolean;
  /** `steps` only: a line at the left of the bar, such as how many the search found. It stands even for a single page. */
  note?: ReactNode;
}

// The first and last page and two either side of the current one; the rest fold into a gap, so hundreds of pages stay one line.
function pageWindow(page: number, pageCount: number): Array<number | null> {
  const out: Array<number | null> = [];
  for (let n = 1; n <= pageCount; n++) {
    if (n === 1 || n === pageCount || Math.abs(n - page) <= 2) out.push(n);
    else if (out[out.length - 1] !== null) out.push(null);
  }
  return out;
}

/** The page bar at the foot of a list screen. Nothing is drawn for a single page without a `note`. */
export function AdminPagination({ page, pageCount, onPage, steps, note, className, ...rest }: Props) {
  const noted = steps && note != null;
  if (pageCount <= 1 && !noted) return null;
  if (pageCount <= 1) return <div className={cx('admin-pagination admin-pagination--noted', className)} {...rest}><div className="admin-pagination__note">{note}</div></div>;
  if (steps) {
    return (
      <nav className={cx('admin-pagination', noted && 'admin-pagination--noted', className)} aria-label={t('part.pagination.label')} {...rest}>
        {noted && <div className="admin-pagination__note">{note}</div>}
        <div className="admin-pagination__inner">
          <button type="button" data-looks="keeps" className="button button--sm button--dark" aria-label={t('part.pagination.prev')}
            disabled={page <= 1} onClick={() => onPage(page - 1)}>{t('part.pagination.prevShort')}</button>
          <span className="admin-filter-count">{page} / {pageCount}</span>
          <button type="button" data-looks="keeps" className="button button--sm button--dark" aria-label={t('part.pagination.next')}
            disabled={page >= pageCount} onClick={() => onPage(page + 1)}>{t('part.pagination.nextShort')}</button>
        </div>
      </nav>
    );
  }
  return (
    <nav className={cx('admin-pagination', className)} aria-label={t('part.pagination.label')} {...rest}>
      <div className="admin-pagination__inner">
        <button type="button" data-looks="keeps" className="button button--dark button--sm" aria-label={t('part.pagination.prev')}
          disabled={page <= 1} onClick={() => onPage(page - 1)}>‹</button>
        {pageWindow(page, pageCount).map((n, i) => n === null
          ? <span key={`gap${i}`} className="admin-pagination__gap">…</span>
          : (
            <button key={n} type="button" data-looks="keeps" className={cx('button button--sm', n === page ? 'button--primary' : 'button--dark')}
              aria-current={n === page ? 'page' : undefined} onClick={() => onPage(n)}>{n}</button>
          ))}
        <button type="button" data-looks="keeps" className="button button--dark button--sm" aria-label={t('part.pagination.next')}
          disabled={page >= pageCount} onClick={() => onPage(page + 1)}>›</button>
      </div>
    </nav>
  );
}
