import type { HTMLAttributes } from 'react';
import { cx } from './cx';

interface Props extends HTMLAttributes<HTMLDivElement> {
  /** A tab panel of a list screen with several tabs — it stands where the root would and pins its own bars. */
  panel?: boolean;
}

export function AdminList({ panel, className, ...rest }: Props) {
  return <div className={cx(panel ? 'admin-list__panel' : 'admin-list', className)} {...rest} />;
}
