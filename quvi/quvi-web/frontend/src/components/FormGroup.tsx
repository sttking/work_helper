import type { ReactNode } from 'react';
import { cx } from './cx';
import { InfoTipHead } from './InfoTip';

interface Props {
  label?: ReactNode;
  htmlFor?: string;
  /** Marks the label only — put `required` on the control too. */
  required?: boolean;
  /** Label and a short control (an on/off segmented) on one line. */
  inline?: boolean;
  /** Stays on screen: a short state or format cue. Background and examples go into an `<InfoTip>` via `labelExtra`. */
  hint?: ReactNode;
  /** Why this field will not save — one line under it. */
  error?: ReactNode;
  /** Stands right after the label (an `<InfoTip>`), never inside the `<label>`. */
  labelExtra?: ReactNode;
  className?: string;
  children?: ReactNode;
}

export function FormGroup({ label, htmlFor, required, inline, hint, error, labelExtra, className, children }: Props) {
  const labelEl = label != null && (
    <label className="form__label" htmlFor={htmlFor}>
      {label}
      {required && <span className="form__required" aria-hidden="true"> *</span>}
    </label>
  );
  return (
    <div className={cx('form__group', inline && 'form__group--inline', className)}>
      {labelExtra ? <InfoTipHead>{labelEl}{labelExtra}</InfoTipHead> : labelEl}
      {children}
      {hint != null && <p className="form__hint">{hint}</p>}
      {error != null && error !== false && <p className="form__error" role="alert">{error}</p>}
    </div>
  );
}
