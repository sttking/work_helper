import { useRef } from 'react';

type Same<T> = (a: T, b: T) => boolean;

export function sameList<T>(a: readonly T[], b: readonly T[], same: Same<T> = Object.is): boolean {
  return a.length === b.length && a.every((x, i) => same(x, b[i]));
}

/** Two records of the same fields, compared one level deep. */
export function sameFields<T extends object>(a: T, b: T, same: Same<unknown> = Object.is): boolean {
  const keys = Object.keys(a) as (keyof T)[];
  return keys.length === Object.keys(b).length && keys.every((k) => same(a[k], b[k]));
}

/**
 * The map just computed, holding the previous render's value wherever nothing changed — and the previous map itself when none did.
 * A row drawn with `memo` compares its props by identity; a value rebuilt on every stream event would redraw it each time.
 */
export function useKeptMap<K, V>(next: Map<K, V>, same: Same<V>): Map<K, V> {
  const last = useRef(next);
  if (last.current === next) return next;
  const before = last.current;
  let changed = before.size !== next.size;
  for (const [key, value] of next) {
    const was = before.get(key);
    if (was !== undefined && same(was, value)) next.set(key, was);
    else changed = true;
  }
  last.current = changed ? next : before;
  return last.current;
}
