import type { ComponentPropsWithRef, ComponentPropsWithoutRef } from 'react';
import { cx } from './cx';

type Look = { variant?: ButtonVariant; size?: ButtonSize; square?: boolean; full?: boolean };

function look({ variant, size, square, full }: Look): string {
  return cx('button', variant && `button--${variant}`, size && `button--${size}`, square && 'button--square', full && 'button--full');
}

export type ButtonVariant = 'primary' | 'secondary' | 'danger' | 'dark' | 'ghost' | 'icon' | 'dashed';
export type ButtonSize = 'xs' | 'sm' | 'md' | 'lg';

interface Props extends ComponentPropsWithRef<'button'> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  /** Icon only — give it an `aria-label`; the button's name is not on it. */
  square?: boolean;
  full?: boolean;
  /** Work in progress: disabled at once, the label keeps its width and a spinner takes its place after 300ms. */
  busy?: boolean;
}

// `type` defaults to "button" — a bare <button> in a <form> submits it.
export function Button({ variant, size, square, full, busy, className, disabled, type = 'button', ...rest }: Props) {
  return (
    <button type={type} disabled={disabled || busy} aria-busy={busy || undefined}
      className={cx(look({ variant, size, square, full }), busy && 'button--busy', className)}
      {...rest} />
  );
}

/** A button that goes to an address — an `<a>`, so a middle click or ctrl-click opens it in a new tab. */
export function ButtonLink({ variant, size, square, full, className, ...rest }: Look & ComponentPropsWithoutRef<'a'>) {
  return <a className={cx(look({ variant, size, square, full }), className)} {...rest} />;
}
