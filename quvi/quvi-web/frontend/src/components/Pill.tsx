import type { ButtonHTMLAttributes, HTMLAttributes } from 'react';
import { cx } from './cx';

export type PillTone = 'blue' | 'green' | 'red' | 'amber' | 'purple' | 'indigo' | 'neutral';

interface Props extends HTMLAttributes<HTMLSpanElement> {
  tone?: PillTone;
  rounded?: boolean;
  uppercase?: boolean;
}

/** A kind chip — what a thing belongs to. Success or failure is a `StatusBadge`, never a colour here. */
export function Pill({ tone = 'neutral', rounded, uppercase, className, ...rest }: Props) {
  return <span className={cx('pill', `pill--${tone}`, rounded && 'pill--rounded', uppercase && 'pill--uppercase', className)} {...rest} />;
}

/** A chip that filters by its kind when pressed — wraps one `Pill` or `StatusBadge`; `pressed` while that filter is on. */
export function ChipButton({ pressed, className, ...rest }: { pressed: boolean } & ButtonHTMLAttributes<HTMLButtonElement>) {
  return <button type="button" aria-pressed={pressed} className={cx('chip-button', className)} {...rest} />;
}
