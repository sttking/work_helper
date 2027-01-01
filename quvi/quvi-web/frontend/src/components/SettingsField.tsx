import type { FormEvent, HTMLAttributes, ReactNode } from 'react';
import { cx } from './cx';
import { InfoTipHead } from './InfoTip';

/** Rows of a settings card — goes straight inside a padding-less `.card` so the row lines span the card. */
export function SettingsFields({ beside, wideControl, className, children }: {
  /** Fixed 14rem label column with the control right beside it — for a card spanning the column. */
  beside?: boolean;
  /** 15rem control column for the whole card, when a value does not fit 12rem. */
  wideControl?: boolean;
  className?: string;
  children?: ReactNode;
}) {
  return (
    <div className={cx('settings-fields', beside && 'settings-fields--beside', wideControl && 'settings-fields--wide-control', className)}>
      {children}
    </div>
  );
}

/** A named bunch of rows of a different kind in a `beside` card; lines fall between bunches only. */
export function SettingsFieldsGroup({ title, actions, children }: { title: ReactNode; actions?: ReactNode; children?: ReactNode }) {
  const name = <div className="settings-fields__group-title">{title}</div>;
  return (
    <div className="settings-fields__group">
      {actions != null ? <div className="settings-fields__group-head">{name}{actions}</div> : name}
      {children}
    </div>
  );
}

interface FieldProps {
  label: ReactNode;
  /** The control's id — clicking the label then reaches the control. */
  htmlFor?: string;
  /** One short line: state or a cue. Background and examples go into an InfoTip in `labelExtra`. */
  desc?: ReactNode;
  /** Stands right after the label, outside the `<label>` (an InfoTip). */
  labelExtra?: ReactNode;
  control: ReactNode;
  /** The control is a switch — pins it to the right edge line. */
  switch?: boolean;
  /** Long value (address, path) in a `beside` card: the control takes the rest of the row. */
  fill?: boolean;
  /** Number or short choice in a `beside` card: 9rem. */
  short?: boolean;
  /** Depends on an on/off above that is off: dimmed but still editable. */
  off?: boolean;
  /** Control under the label at full width (multi-line text, tags). */
  stacked?: boolean;
  className?: string;
}

export function SettingsField({ label, htmlFor, desc, labelExtra, control, switch: isSwitch, fill, short, off, stacked, className }: FieldProps) {
  const labelEl = <label className="settings-field__label" htmlFor={htmlFor}>{label}</label>;
  return (
    <div className={cx('settings-field', isSwitch && 'settings-field--switch', fill && 'settings-field--fill', short && 'settings-field--short',
      off && 'settings-field--off', stacked && 'settings-field--stacked', className)}>
      <div className="settings-field__text">
        {labelExtra ? <InfoTipHead>{labelEl}{labelExtra}</InfoTipHead> : labelEl}
        {desc != null && <span className="settings-field__desc">{desc}</span>}
      </div>
      <div className="settings-field__control">{control}</div>
    </div>
  );
}

/**
 * What a row's button opens right under that row (password fields, the second factor's steps) — web_quvi's
 * `gnb-account__sub`. With `onSubmit` it is the form, so Enter in a field submits it.
 */
export function SettingsFieldSub({ onSubmit, className, ...rest }: Omit<HTMLAttributes<HTMLElement>, 'onSubmit'> & {
  onSubmit?: (ev: FormEvent<HTMLFormElement>) => void;
}) {
  const cls = cx('settings-field__sub', className);
  return onSubmit ? <form className={cls} onSubmit={onSubmit} {...rest} /> : <div className={cls} {...rest} />;
}

/**
 * A read-only row with no control — a short line (when, which group) over a body of text kept as written. web_quvi's
 * `settings-row` with its desc above its label (the update history's lines).
 */
export function SettingsFieldNote({ meta, children, className }: { meta?: ReactNode; children?: ReactNode; className?: string }) {
  return (
    <div className={cx('settings-field', 'settings-field--note', className)}>
      <div className="settings-field__text">
        {meta != null && <span className="settings-field__desc">{meta}</span>}
        {children != null && <span className="settings-field__body">{children}</span>}
      </div>
    </div>
  );
}
