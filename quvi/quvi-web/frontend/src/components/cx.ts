/** Joins class names, dropping the falsy ones — `cx('button', primary && 'button--primary')`. */
export function cx(...names: Array<string | false | null | undefined>): string {
  return names.filter(Boolean).join(' ');
}
