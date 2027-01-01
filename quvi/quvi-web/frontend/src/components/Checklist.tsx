import { useRef, useState } from 'react';
import { t } from '../i18n';
import { cx } from './cx';

export interface ChecklistItem {
  value: string;
  label: string;
  /** Clipped to two lines in a grouped list; the full text is the `title`. */
  description?: string;
  disabled?: boolean;
  /** A short tag after the name in a grouped list (where an item came from); `noteTitle` says why. */
  note?: string;
  noteTitle?: string;
  testId?: string;
}

export interface ChecklistGroup {
  name: string;
  items: ChecklistItem[];
}

interface Common {
  value: string[];
  onChange: (next: string[]) => void;
  id?: string;
  className?: string;
  'aria-label'?: string;
}

/**
 * Pick several — never a `<select multiple>`, which only people who know ctrl-click can use.
 * `chips` flows a dozen short names on one line; `groups` (tens of items with descriptions) adds a filter, per-group select-all and counts.
 */
type Props = Common & ({ items: ChecklistItem[]; chips?: boolean; groups?: undefined } | { groups: ChecklistGroup[]; items?: undefined; chips?: undefined });

export function Checklist(props: Props) {
  const { value, onChange, id, className } = props;
  const chosen = new Set(value);
  const toggle = (item: string, on: boolean) => onChange(on ? [...value.filter((v) => v !== item), item] : value.filter((v) => v !== item));

  if (props.groups) return <GroupedChecklist {...props} groups={props.groups} chosen={chosen} toggle={toggle} />;
  return (
    <div id={id} role="group" aria-label={props['aria-label']}
      className={cx('form__checklist', props.chips && 'form__checklist--chips', className)}>
      {props.items.map((item) => (
        <label key={item.value} className="form__checklist-item" title={item.description}>
          <input type="checkbox" checked={chosen.has(item.value)} disabled={item.disabled} data-testid={item.testId}
            onChange={(e) => toggle(item.value, e.target.checked)} />
          <span>{item.label}</span>
        </label>
      ))}
    </div>
  );
}

function GroupedChecklist({ groups, value, onChange, id, className, chosen, toggle, ...rest }: Common & {
  groups: ChecklistGroup[]; chosen: Set<string>; toggle: (item: string, on: boolean) => void;
}) {
  const [query, setQuery] = useState('');
  const root = useRef<HTMLDivElement>(null);
  const q = query.trim().toLowerCase();
  const shown = (item: ChecklistItem) => q === '' || `${item.label} ${item.description ?? ''}`.toLowerCase().includes(q);
  // A disabled row is neither counted nor switched by select-all — select-all would slip it into the saved value.
  const pickable = (items: ChecklistItem[]) => items.filter((i) => !i.disabled);
  let on = 0;
  let total = 0;
  for (const g of groups) {
    const boxes = pickable(g.items);
    on += boxes.filter((i) => chosen.has(i.value)).length;
    total += boxes.length;
  }
  const visible = groups.map((g) => ({ ...g, seen: g.items.filter(shown) })).filter((g) => g.seen.length > 0);

  // Select-all while filtering touches only the rows on screen — a hidden row changing would save a value nobody saw.
  const setGroup = (items: ChecklistItem[], checked: boolean) => {
    const keys = new Set(pickable(items).map((i) => i.value));
    const others = value.filter((v) => !keys.has(v));
    onChange(checked ? [...others, ...keys] : others);
  };

  const filter = (next: string) => {
    // Hold the height from before filtering — a shrinking list re-centres a modal and moves the boxes under the hand.
    const el = root.current;
    if (el && !el.style.minHeight) el.style.minHeight = `${el.getBoundingClientRect().height}px`;
    setQuery(next);
  };

  return (
    <div ref={root} id={id} role="group" aria-label={rest['aria-label']} className={cx('form__checklist', 'form__checklist--grouped', className)}>
      <div className="form__checklist-bar">
        <input type="search" className="settings-input form__checklist-filter" value={query} onChange={(e) => filter(e.target.value)}
          placeholder={t('part.checklist.filter')} aria-label={t('part.checklist.filter')} />
        <span className="form__checklist-total">{t('part.checklist.selectedOf', { count: on, total })}</span>
      </div>
      {visible.map((g) => {
        const boxes = pickable(g.items);
        const checked = boxes.filter((i) => chosen.has(i.value)).length;
        return (
          <section key={g.name} className="form__checklist-group">
            <label className="form__checklist-group-head">
              <input type="checkbox" checked={boxes.length > 0 && checked === boxes.length}
                ref={(el) => { if (el) el.indeterminate = checked > 0 && checked < boxes.length; }}
                onChange={(e) => setGroup(g.seen, e.target.checked)} />
              <span>{g.name}</span>
              <span className="form__checklist-group-count">{checked}/{boxes.length}</span>
            </label>
            {g.seen.map((item) => (
              <label key={item.value} className="form__checklist-item">
                <input type="checkbox" checked={chosen.has(item.value)} disabled={item.disabled} data-testid={item.testId}
                  onChange={(e) => toggle(item.value, e.target.checked)} />
                <span className="form__checklist-text">
                  <span className="form__checklist-name">
                    {item.label}
                    {item.note && <> <span className="pill pill--amber" title={item.noteTitle}>{item.note}</span></>}
                  </span>
                  {item.description && <span className="form__checklist-desc" title={item.description}>{item.description}</span>}
                </span>
              </label>
            ))}
          </section>
        );
      })}
      {visible.length === 0 && <p className="settings-hint form__checklist-none">{t('part.empty')}</p>}
    </div>
  );
}
