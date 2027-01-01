import type { HTMLAttributes, ReactNode } from 'react';
import { t } from '../i18n';
import { cx } from './cx';

/** Only for a result compared on some columns: the tag under each compared column's name, and the one for all the rest. */
export interface ResultPreviewMarks {
  compared: Record<string, string>;
  /** Without it the other columns are left unmarked. */
  rest?: string;
}

interface Props extends Omit<HTMLAttributes<HTMLDivElement>, 'children'> {
  label?: ReactNode;
  columns: string[];
  rows: ReactNode[][];
  marks?: ResultPreviewMarks;
  /** Stands in for the table when there are no columns; defaults to `part.empty`. */
  empty?: ReactNode;
}

/** A query result as a grid that keeps its cell lines, scrolling within 200px under a sticky head. */
export function ResultPreview({ label, columns, rows, marks, empty, className, ...rest }: Props) {
  const markOf = (col: string) => {
    if (!marks) return null;
    if (col in marks.compared) return { cls: 'result-preview__col--compared', tag: marks.compared[col] };
    return marks.rest ? { cls: 'result-preview__col--skipped', tag: marks.rest } : null;
  };
  const marked = columns.map(markOf);
  return (
    <div className={cx('result-preview', className)} {...rest}>
      {label != null && <div className="result-preview__header"><span className="result-preview__label">{label}</span></div>}
      {columns.length === 0
        ? <div className="result-preview__empty">{empty ?? t('part.empty')}</div>
        : (
          <div className="result-preview__table-wrapper">
            <table className="result-preview__table">
              <thead>
                <tr>
                  {columns.map((col, i) => (
                    <th key={i} className={marked[i]?.cls}>
                      {col}
                      {marked[i] && <span className="result-preview__col-tag">{marked[i]!.tag}</span>}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {rows.map((row, r) => (
                  <tr key={r}>{columns.map((_, i) => <td key={i} className={marked[i]?.cls}>{row[i]}</td>)}</tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
    </div>
  );
}
