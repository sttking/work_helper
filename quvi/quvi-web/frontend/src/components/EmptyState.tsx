import type { HTMLAttributes } from 'react';
import { cx } from './cx';

/** An empty place outside a table, centred. Inside a table use `AdminTableEmpty`. */
export function EmptyState({ className, ...rest }: HTMLAttributes<HTMLDivElement>) {
  return <div className={cx('empty-state', className)} {...rest} />;
}
