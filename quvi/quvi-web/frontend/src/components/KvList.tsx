import type { HTMLAttributes, ReactNode } from 'react';
import { cx } from './cx';

export interface KvItem {
  label: ReactNode;
  value: ReactNode;
  /** A sub-item of the row above — indented, smaller. */
  sub?: boolean;
  /** The value is several chips that wrap. */
  chips?: boolean;
}

interface Props extends Omit<HTMLAttributes<HTMLDivElement>, 'title'> {
  items: KvItem[];
  title?: ReactNode;
  /** At the title row's right end. */
  titleActions?: ReactNode;
  /** The name above its value — for narrow boxes where long values would break beside a 9rem name column. */
  stacked?: boolean;
}

/** Read-only label … value rows. A row with a control that changes the value is a settings field, not this. */
export function KvList({ items, title, titleActions, stacked, className, ...rest }: Props) {
  return (
    <>
      {title !== undefined && (
        <div className="kv-list__title">
          {title}
          {titleActions !== undefined && <span className="kv-list__title-actions">{titleActions}</span>}
        </div>
      )}
      <div className={cx('kv-list', stacked && 'kv-list--stacked', className)} {...rest}>
        {items.map((item, i) => (
          <div key={i} className="kv-list__row">
            <span className={cx('kv-list__key', item.sub && 'kv-list__key--sub')}>{item.label}</span>
            <span className={cx('kv-list__value', item.chips && 'kv-list__value--chips')}>{item.value}</span>
          </div>
        ))}
      </div>
    </>
  );
}
