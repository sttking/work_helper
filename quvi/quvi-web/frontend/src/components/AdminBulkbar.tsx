import type { HTMLAttributes, ReactNode } from 'react';
import { t } from '../i18n';
import { cx } from './cx';

interface Props extends HTMLAttributes<HTMLDivElement> {
  /** How many rows are picked. At 0 the bar is not drawn at all — a disabled button cannot say why it is disabled. */
  count: number;
  /** The actions on the picked rows; they stand at the bar's right end. */
  actions?: ReactNode;
  /** Sits as the last child of its panel and sticks to its foot, so picking does not push the rows under the pointer. */
  bottom?: boolean;
}

export function AdminBulkbar({ count, actions, bottom, className, children, ...rest }: Props) {
  if (count <= 0) return null;
  return (
    <div className={cx('admin-bulkbar', bottom && 'admin-bulkbar--bottom', className)} {...rest}>
      <span className="admin-bulkbar__count">{t('part.bulk.count', { count })}</span>
      {children}
      {actions !== undefined && <div className="admin-bulkbar__actions">{actions}</div>}
    </div>
  );
}
