import { cx } from './cx';

interface Props {
  userId: string | null | undefined;
  /** The name the server sent with the record. Without one (or equal to the id) the id is shown bare, without the part. */
  name?: string | null;
  className?: string;
}

/** A person by name, the account id on hover. Nothing for an empty id — the placeholder is the caller's. */
export function Person({ userId, name, className }: Props) {
  if (!userId) return null;
  if (!name || name === userId) return <>{userId}</>;
  return <span className={cx('person', className)} data-tooltip={userId}>{name}</span>;
}
