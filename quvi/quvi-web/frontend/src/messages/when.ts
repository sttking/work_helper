import { t } from '../i18n';
import { dayOf, formatClock, formatDate, formatDay, formatMonthDay, type TimePrefs } from '../time';

const DAY_MS = 86_400_000;

function nearDay(ms: number, prefs: TimePrefs, now: number): 'today' | 'yesterday' | null {
  const day = dayOf(ms, prefs);
  if (day === dayOf(now, prefs)) return 'today';
  return day === dayOf(now - DAY_MS, prefs) ? 'yesterday' : null;
}

/** 말 사이의 날짜 줄 — 오늘, 어제, 그 앞은 날짜. */
export function dayLine(ms: number, prefs: TimePrefs, now = Date.now()): string {
  const near = nearDay(ms, prefs, now);
  return near === null ? formatDay(ms, prefs, now) : t(`rooms.day.${near}`);
}

/** 목록 줄의 때 — 오늘은 시각, 어제, 올해는 월·일, 그 앞은 날짜. */
export function rowTime(ms: number, prefs: TimePrefs, now = Date.now()): string {
  const near = nearDay(ms, prefs, now);
  if (near === 'today') return formatClock(ms, prefs);
  if (near === 'yesterday') return t('rooms.day.yesterday');
  return dayOf(ms, prefs).slice(0, 4) === dayOf(now, prefs).slice(0, 4) ? formatMonthDay(ms, prefs) : formatDate(ms, prefs);
}
