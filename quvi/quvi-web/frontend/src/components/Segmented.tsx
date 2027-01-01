import type { ReactNode } from 'react';
import { cx } from './cx';

export interface SegmentedOption<V extends string> {
  value: V;
  label: ReactNode;
  /** Makes the option a link — use it where the address is the source of truth, so a new tab and sharing work. With
   *  `onChange`, a plain click calls it instead of loading the address. */
  href?: string;
  /** How many remain if picked; `null` while unknown draws the wait mark (0 and "unknown" differ). */
  count?: number | null;
  /** Nothing is left behind it: drawn faint, still pickable. The picked option is never faint. */
  faint?: boolean;
  testId?: string;
}

interface Props<V extends string> {
  options: SegmentedOption<V>[];
  value: V;
  onChange?: (value: V) => void;
  sm?: boolean;
  wrap?: boolean;
  /** As wide as its place, the options sharing the width — the pick that swaps the whole list below. */
  full?: boolean;
  /** While a pick is being saved — every option is held. */
  disabled?: boolean;
  'aria-label'?: string;
  className?: string;
}

/** One value among a few short ones (period presets, window length) — buttons side by side would read as separate actions. */
export function Segmented<V extends string>({ options, value, onChange, sm, wrap, full, disabled, className, ...rest }: Props<V>) {
  return (
    <div role="group" aria-label={rest['aria-label']} className={cx('segmented', sm && 'segmented--sm', wrap && 'segmented--wrap', full && 'segmented--full', className)}>
      {options.map((o) => {
        const on = o.value === value;
        const cls = cx('segmented__option', on ? 'segmented__option--active' : o.faint && 'segmented__option--faint');
        const body = (
          <>
            {o.label}
            {o.count !== undefined && <span className="segmented__count">{o.count === null ? '–' : o.count}</span>}
          </>
        );
        return o.href != null ? (
          <a key={o.value} href={o.href} className={cls} data-testid={o.testId} aria-current={on ? 'true' : undefined}
            onClick={(e) => {
              // With `onChange` a plain click stays on the page; a new-tab or new-window click still follows the address.
              if (!onChange || e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
              e.preventDefault();
              onChange(o.value);
            }}>
            {body}
          </a>
        ) : (
          <button key={o.value} type="button" className={cls} data-testid={o.testId} aria-pressed={on} disabled={disabled} onClick={() => onChange?.(o.value)}>
            {body}
          </button>
        );
      })}
    </div>
  );
}
