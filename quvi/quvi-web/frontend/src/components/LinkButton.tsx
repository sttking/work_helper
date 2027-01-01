import type { ComponentPropsWithRef } from 'react';
import { cx } from './cx';

/** Reads as a link inside a sentence but does something in place (opens a window) rather than going somewhere — that is an `<a>`. */
export function LinkButton({ className, type = 'button', ...rest }: ComponentPropsWithRef<'button'>) {
  return <button type={type} className={cx('link-button', className)} {...rest} />;
}
