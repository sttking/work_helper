import type { ComponentPropsWithoutRef, ReactNode } from 'react';
import { cx } from './cx';

type Div = ComponentPropsWithoutRef<'div'>;

/** Form screen root: `AdminFormBar` stays put and only `AdminFormBody` scrolls. The parent gives the height. */
export function AdminForm({ className, ...rest }: Div) {
  return <div className={cx('admin-form', className)} {...rest} />;
}

/** Handles that act on the whole screen (tabs, reload, save) — not filters; those are `admin-filters`. `note` says what is being edited. */
export function AdminFormBar({ note, actions, className, children, ...rest }: Div & { note?: ReactNode; actions?: ReactNode }) {
  return (
    <div className={cx('admin-form__bar', className)} {...rest}>
      {children}
      {note != null && <span className="admin-form__bar-note">{note}</span>}
      {actions != null && <div className="admin-form__bar-actions">{actions}</div>}
    </div>
  );
}

export function AdminFormBody({ className, ...rest }: Div) {
  return <div className={cx('admin-form__body', className)} {...rest} />;
}

/** The 45rem centred column. `wide` only for a table whose columns fold at 45rem — never a form. */
export function AdminFormPanel({ wide, className, ...rest }: Div & { wide?: boolean }) {
  return <div className={cx('admin-form__panel', wide && 'admin-form__panel--wide', className)} {...rest} />;
}

export function AdminFormActions({ className, ...rest }: Div) {
  return <div className={cx('admin-form__actions', className)} {...rest} />;
}
