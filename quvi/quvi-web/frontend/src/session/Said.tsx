import type { HTMLAttributes } from 'react';
import { cx } from '../components/cx';
import { dayOf, formatClock, formatDateTime, formatDay, formatTimestamp, useEachMinute, useTimePrefs } from '../time';
import type { Row } from './reducer';
import type { AgentMessageEntry, UserMessageEntry } from './types';

/** 말풍선 곁의 시각 — 그 사람의 시간 표시로(상대 시간을 고른 사람에게는 「3분 전」). 모르면 없다. */
export function SaidAt({ at, className }: { at: number | undefined; className?: string }) {
  const prefs = useTimePrefs();
  useEachMinute(prefs.timeDisplay === 'relative');
  if (at === undefined) return null;
  return (
    <time className={cx('said-at', className)} dateTime={new Date(at).toISOString()} title={formatDateTime(at, prefs)}>
      {prefs.timeDisplay === 'relative' ? formatTimestamp(at, prefs) : formatClock(at, prefs)}
    </time>
  );
}

/** 말 사이에 가운데로 서는 한 줄, 양옆에 가로줄 — 날짜와, 앞부분이 요약으로 바뀌었다는 안내. */
export function SaidMark({ className, children, ...rest }: HTMLAttributes<HTMLDivElement>) {
  return <div className={cx('said-mark', className)} {...rest}><span className="said-mark__text">{children}</span></div>;
}

/** 날이 바뀐 자리의 날짜. */
export function DayLine({ at }: { at: number }) {
  const prefs = useTimePrefs();
  return <SaidMark role="separator" data-testid="day-line">{formatDay(at, prefs)}</SaidMark>;
}

/** 날짜 줄이 앞에 설 말 — 앞의 말과 날이 다른 말. 맨 처음 말은 오늘이 아닐 때만. */
export function dayStarts(rows: readonly Row[], now = Date.now()): Map<string, number> {
  const out = new Map<string, number>();
  let day = dayOf(now);
  for (const row of rows) {
    if (row.entry.type !== 'userMessage' && row.entry.type !== 'agentMessage') continue;
    const at = (row.entry as UserMessageEntry | AgentMessageEntry).at;
    if (at === undefined) continue;
    const its = dayOf(at);
    if (its !== day) out.set(row.key, at);
    day = its;
  }
  return out;
}
