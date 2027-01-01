import { t } from '../i18n';
import type { KeepDays, RoomKind } from './api';

const KINDS: RoomKind[] = ['direct', 'group', 'notice'];

/** 목록 위의 보관 기간 — 모든 종류가 같으면 한 문장, 다르면 정한 종류만 나열한다. 정한 것이 없으면 null. */
export function keepSentence(days: KeepDays | undefined): string | null {
  const set = KINDS.filter((kind) => (days?.[kind] ?? 0) > 0);
  if (days === undefined || set.length === 0) return null;
  if (set.length === KINDS.length && set.every((kind) => days[kind] === days[set[0]])) return t('rooms.keep', { n: days[set[0]]! });
  return t('rooms.keep.byKind', { kinds: set.map((kind) => t(`rooms.keep.${kind}`, { n: days[kind]! })).join(', ') });
}
