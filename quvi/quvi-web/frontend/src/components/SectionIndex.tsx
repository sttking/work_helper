import type { HTMLAttributes, ReactNode } from 'react';
import { cx } from './cx';

export interface SectionIndexItem {
  id: string;
  label: ReactNode;
  meta?: ReactNode;
  /** The accessible name of the unsaved-changes dot; the dot shows only when this is set. */
  dot?: string;
}

interface Props extends Omit<HTMLAttributes<HTMLElement>, 'title' | 'onSelect'> {
  items: SectionIndexItem[];
  /** The section in view. */
  active?: string;
  onSelect: (id: string) => void;
  /** Whether the margin beside the column holds the list. Measuring it is the screen's (ResizeObserver) — not a container
   *  query: containment on the body would make it the box of every position:fixed tooltip inside and clip them. */
  fits: boolean;
  title?: ReactNode;
  /** Explains the dot; shown under the list only while some item has one. */
  legend?: ReactNode;
}

export function SectionIndex({ items, active, onSelect, fits, title, legend, className, ...rest }: Props) {
  return (
    <nav className={cx('section-index', fits && 'section-index--fits', className)} {...rest}>
      <div className="section-index__inner">
        {title !== undefined && <div className="section-index__title">{title}</div>}
        <ul className="section-index__list">
          {items.map((item) => {
            const on = item.id === active;
            return (
              <li key={item.id}>
                <button type="button" data-looks="" className={cx('section-index__item', on && 'section-index__item--active')}
                  aria-current={on ? 'true' : undefined} onClick={() => onSelect(item.id)}>
                  {item.label}
                  {item.dot && <span className="section-index__dot" role="img" aria-label={item.dot} title={item.dot} />}
                  {item.meta !== undefined && <span className="section-index__meta">{item.meta}</span>}
                </button>
              </li>
            );
          })}
        </ul>
        {legend !== undefined && items.some((item) => item.dot) && (
          <p className="section-index__legend"><span className="section-index__dot" aria-hidden="true" />{legend}</p>
        )}
      </div>
    </nav>
  );
}
