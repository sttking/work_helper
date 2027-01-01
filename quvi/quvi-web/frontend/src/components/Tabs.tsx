import { useRef, type KeyboardEvent, type ReactNode } from 'react';
import { cx } from './cx';

export interface TabItem<V extends string> {
  id: V;
  label: ReactNode;
  count?: number;
  testId?: string;
}

interface Props<V extends string> {
  tabs: TabItem<V>[];
  value: V;
  onChange: (id: V) => void;
  /** Ties each tab to its panel (`aria-controls`); spread `tabPanelProps(idPrefix, id)` on the panel. */
  idPrefix?: string;
  /** Quiet pill tabs for a panel already under a tab strip. */
  sm?: boolean;
  /** Filled pills with no line — for a screen of cards under a title of its own. */
  pill?: boolean;
  /** Wraps the strip in `.tabs-head` so its line runs under `actions` to the row's end. */
  head?: boolean;
  actions?: ReactNode;
  /** The head row's layout (flex, gap, margins) is the screen's — the part only draws the line. */
  headClassName?: string;
  'aria-label'?: string;
  className?: string;
}

/**
 * Swaps different things within one screen. ⛔ Not for one list split by state — that is a filter.
 * One Tab stop for the strip (roving tabindex); arrows, Home and End move and open at once.
 */
export function Tabs<V extends string>({ tabs, value, onChange, idPrefix, sm, pill, head, actions, headClassName, className, ...rest }: Props<V>) {
  const buttons = useRef<Array<HTMLButtonElement | null>>([]);

  const onKeyDown = (ev: KeyboardEvent<HTMLDivElement>) => {
    const at = buttons.current.findIndex((b) => b === document.activeElement);
    if (at < 0) return;
    const last = tabs.length - 1;
    const next = ev.key === 'ArrowLeft' ? (at + last) % tabs.length
      : ev.key === 'ArrowRight' ? (at + 1) % tabs.length
      : ev.key === 'Home' ? 0
      : ev.key === 'End' ? last
      : null;
    if (next === null) return;
    ev.preventDefault();
    buttons.current[next]?.focus();
    onChange(tabs[next].id);
  };

  const strip = (
    <div role="tablist" translate="no" aria-label={rest['aria-label']} className={cx('tabs', sm && 'tabs--sm', pill && 'tabs--pill', className)} onKeyDown={onKeyDown}>
      {tabs.map((tab, i) => {
        const on = tab.id === value;
        return (
          <button key={tab.id} ref={(el) => { buttons.current[i] = el; }} type="button" role="tab" data-tab={tab.id} data-testid={tab.testId}
            id={idPrefix ? `${idPrefix}-tab-${tab.id}` : undefined}
            aria-controls={idPrefix ? `${idPrefix}-panel-${tab.id}` : undefined}
            aria-selected={on} tabIndex={on ? 0 : -1}
            className={cx('tabs__tab', on && 'tabs__tab--active')} onClick={() => onChange(tab.id)}>
            {tab.label}
            {tab.count !== undefined && <span className="tabs__count">{tab.count}</span>}
          </button>
        );
      })}
    </div>
  );
  if (!head && actions === undefined) return strip;
  return <div className={cx('tabs-head', headClassName)}>{strip}{actions}</div>;
}

/** The panel half of the `idPrefix` wiring. */
export function tabPanelProps(idPrefix: string, id: string) {
  return { id: `${idPrefix}-panel-${id}`, role: 'tabpanel', 'aria-labelledby': `${idPrefix}-tab-${id}` } as const;
}
