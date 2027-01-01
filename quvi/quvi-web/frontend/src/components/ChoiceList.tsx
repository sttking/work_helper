import { useId, useRef, type ReactNode } from 'react';
import { cx } from './cx';
import { isHeldOff } from './heldPick';

export interface ChoiceOption<V extends string> {
  value: V;
  title: ReactNode;
  /** The one-line description under the title. */
  meta?: ReactNode;
  /** Opens under the card only while it is picked — fields that belong to that choice. Not used with `row`. */
  more?: ReactNode;
  /** Offered but not pickable now — the card stays, dimmed; say why in `meta`. */
  disabled?: boolean;
  testId?: string;
}

interface Props<V extends string> {
  options: ChoiceOption<V>[];
  value: V | null;
  onChange: (value: V) => void;
  /** Radio group name; one is made up when left out. */
  name?: string;
  /** Three or four short choices side by side. */
  row?: boolean;
  /** Rows of one frame, the `meta` at the right end — a list of the person's things to pick from, not kinds to weigh. */
  framed?: boolean;
  'aria-label'?: string;
  className?: string;
}

/** Pick one where the choice changes the fields below — each radio is a card and the whole card is its label. */
export function ChoiceList<V extends string>({ options, value, onChange, name, row, framed, className, ...rest }: Props<V>) {
  const fallback = useId();
  const group = name ?? fallback;
  return (
    <div role="radiogroup" aria-label={rest['aria-label']} className={cx('choice-list', row && 'choice-list--row', framed && 'choice-list--framed', className)}>
      {options.map((o) => (
        <ChoiceCard key={o.value} option={o} group={group} checked={o.value === value} onPick={() => onChange(o.value)} row={row} />
      ))}
    </div>
  );
}

function ChoiceCard<V extends string>({ option, group, checked, onPick, row }: {
  option: ChoiceOption<V>; group: string; checked: boolean; onPick: () => void; row?: boolean;
}) {
  const card: ReactNode = (
    <label className={cx('choice-list__item', option.disabled && 'choice-list__item--disabled')}>
      <input type="radio" className="choice-list__input" name={group} value={option.value} checked={checked} onChange={onPick}
        disabled={option.disabled} data-testid={option.testId} />
      <span className="choice-list__mark" />
      <span className="choice-list__text">
        <span className="choice-list__title">{option.title}</span>
        {option.meta != null && <span className="choice-list__meta">{option.meta}</span>}
      </span>
    </label>
  );
  if (row || option.more == null) return card;
  // `__more` stays in the DOM so its height can animate; `inert` keeps its fields out of Tab order while folded.
  return (
    <>
      {card}
      <div className="choice-list__more" inert={!checked}>
        <div className="choice-list__more-body">{option.more}</div>
      </div>
    </>
  );
}

export interface PickOption {
  value: string;
  title: ReactNode;
  meta?: ReactNode;
  /** The key that toggles this card, drawn at its right end. */
  hotkey?: string;
}

interface PicksProps {
  options: PickOption[];
  value: string[];
  onChange: (value: string[]) => void;
  /** Checkboxes with square marks instead of radios; a single pick is still the one value in the array. */
  multiple?: boolean;
  /** Radio group name; one is made up when left out. */
  name?: string;
  disabled?: boolean;
  'aria-label'?: string;
  className?: string;
}

/** Pick from cards where nothing is picked yet and the pick may be left out — one (radio) or several (checkbox). */
export function ChoicePicks({ options, value, onChange, multiple, name, disabled, className, ...rest }: PicksProps) {
  const fallback = useId();
  const group = name ?? fallback;
  const toggle = (v: string, on: boolean) => {
    if (!multiple) onChange(on ? [v] : []);
    else onChange(on ? [...value.filter((x) => x !== v), v] : value.filter((x) => x !== v));
  };
  return (
    <div role={multiple ? 'group' : 'radiogroup'} aria-label={rest['aria-label']} className={cx('choice-list', multiple && 'choice-list--multi', className)}>
      {options.map((o) => (
        <label key={o.value} className="choice-list__item">
          <input type={multiple ? 'checkbox' : 'radio'} className="choice-list__input" name={group} value={o.value} disabled={disabled}
            checked={value.includes(o.value)} onChange={(ev) => toggle(o.value, ev.target.checked)}
            onClick={(ev) => { if (!multiple && isHeldOff(ev.currentTarget)) onChange([]); }} />
          <span className="choice-list__mark" />
          <span className="choice-list__text">
            <span className="choice-list__title">{o.title}</span>
            {o.meta != null && <span className="choice-list__meta">{o.meta}</span>}
          </span>
          {o.hotkey !== undefined && <kbd className="choice-list__key" aria-hidden="true">{o.hotkey}</kbd>}
        </label>
      ))}
    </div>
  );
}

export interface ChoiceButton {
  value: string;
  title: ReactNode;
  meta?: ReactNode;
  /** Hard to undo — wears the danger colour before it is pressed, since the press is already the answer. */
  danger?: boolean;
  /** The one the asker filled in beforehand — drawn stronger, never pressed for the person. */
  suggested?: boolean;
  testId?: string;
}

/** Presses this soon after the buttons appear are dropped: they were aimed at what stood there before. */
export const PRESS_GUARD_MS = 500;

/** Answer with one press — each choice is a button, and `onPress` is the answer itself, with nothing to send after it. */
export function ChoiceButtons({ options, onPress, pressed, disabled, className, ...rest }: {
  options: ChoiceButton[];
  onPress: (value: string) => void;
  /** The answer on its way. */
  pressed?: string | null;
  disabled?: boolean;
  'aria-label'?: string;
  className?: string;
}) {
  const shownAt = useRef<number | null>(null);
  return (
    <div role="group" aria-label={rest['aria-label']} className={cx('choice-list', className)}
      ref={(el) => { if (el) shownAt.current ??= performance.now(); }}>
      {options.map((o) => (
        <button key={o.value} type="button" disabled={disabled} aria-busy={o.value === pressed || undefined} data-testid={o.testId}
          className={cx('choice-list__item', 'choice-list__button', o.danger && 'choice-list__button--danger',
            o.suggested && 'choice-list__button--suggested')}
          onClick={() => {
            if (shownAt.current !== null && performance.now() - shownAt.current >= PRESS_GUARD_MS) onPress(o.value);
          }}>
          <span className="choice-list__text">
            <span className="choice-list__title">{o.title}</span>
            {o.meta != null && <span className="choice-list__meta">{o.meta}</span>}
          </span>
        </button>
      ))}
    </div>
  );
}
