import { useSyncExternalStore } from 'react';
import { currentLang } from './i18n';

/**
^ * How the person reads a timestamp: the date and time or the time since, on the 24- or 12-hour clock,
 * in a zone they pinned or else the browser's own. The shell sets this from the person's settings; every screen that
 * draws a timestamp goes through {@link formatTimestamp}.
 */
export type TimeDisplay = 'absolute' | 'relative';
export type Clock = '24h' | '12h';
export interface TimePrefs {
  timeDisplay: TimeDisplay;
  clock: Clock;
  /** Absent: the browser's zone. */
  timeZone?: string;
}

const listeners = new Set<() => void>();
let prefs: TimePrefs = { timeDisplay: 'absolute', clock: '24h' };

export function getTimePrefs(): TimePrefs {
  return prefs;
}

export function setTimePrefs(next: TimePrefs): void {
  prefs = next;
  listeners.forEach((l) => l());
}

export function useTimePrefs(): TimePrefs {
  return useSyncExternalStore((l) => {
    listeners.add(l);
    return () => listeners.delete(l);
  }, getTimePrefs);
}

const minuteListeners = new Set<() => void>();
let minutes = 0;
let minuteTimer: ReturnType<typeof setInterval> | undefined;

/** Draws again every minute while `active` — for a "3 minutes ago" that nothing else redraws. All of them share one timer. */
export function useEachMinute(active: boolean): void {
  useSyncExternalStore((l) => {
    if (!active) return () => undefined;
    minuteListeners.add(l);
    minuteTimer ??= setInterval(() => {
      minutes++;
      minuteListeners.forEach((each) => each());
    }, 60_000);
    return () => {
      minuteListeners.delete(l);
      if (minuteListeners.size > 0) return;
      clearInterval(minuteTimer);
      minuteTimer = undefined;
    };
  }, () => minutes);
}

export function browserZone(): string {
  return Intl.DateTimeFormat().resolvedOptions().timeZone;
}

/** The zones the browser knows, with its own and the pinned one always among them. */
export function zonesOffered(pinned?: string): string[] {
  const known = typeof Intl.supportedValuesOf === 'function' ? Intl.supportedValuesOf('timeZone') : [];
  const all = new Set(known);
  all.add(browserZone());
  if (pinned) all.add(pinned);
  return [...all].sort();
}

// Building an Intl formatter costs far more than using one, and a long conversation formats hundreds of times per redraw.
const formatters = new Map<string, Intl.DateTimeFormat>();

function formatter(lang: string, options: Intl.DateTimeFormatOptions): Intl.DateTimeFormat {
  const key = `${lang}|${JSON.stringify(options)}`;
  let found = formatters.get(key);
  if (!found) {
    found = new Intl.DateTimeFormat(lang, options);
    formatters.set(key, found);
  }
  return found;
}

// A pinned zone this browser does not know is drawn in the browser's own.
function zoneToUse(p: TimePrefs): string | undefined {
  if (!p.timeZone) return undefined;
  try {
    formatter('en', { timeZone: p.timeZone });
    return p.timeZone;
  } catch {
    return undefined;
  }
}

/** A date and time — also what a time inside a sentence uses, and the hover text of a relative timestamp. */
export function formatDateTime(ms: number, p: TimePrefs = prefs): string {
  return formatter(currentLang(), {
    year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
    hourCycle: p.clock === '12h' ? 'h12' : 'h23', timeZone: zoneToUse(p),
  }).format(new Date(ms));
}

/** The date alone — for a column where the time would crowd the row; put {@link formatDateTime} in its `title`. */
export function formatDate(ms: number, p: TimePrefs = prefs): string {
  return formatter(currentLang(), {
    year: 'numeric', month: '2-digit', day: '2-digit', timeZone: zoneToUse(p),
  }).format(new Date(ms));
}

/** The hour and minute alone — beside a message, where the day already stands above it. */
export function formatClock(ms: number, p: TimePrefs = prefs): string {
  return formatter(currentLang(), {
    hour: '2-digit', minute: '2-digit', hourCycle: p.clock === '12h' ? 'h12' : 'h23', timeZone: zoneToUse(p),
  }).format(new Date(ms));
}

/** The day a time falls on, in the person's zone — equal for two times of one day. */
export function dayOf(ms: number, p: TimePrefs = prefs): string {
  return formatter('en-CA', { year: 'numeric', month: '2-digit', day: '2-digit', timeZone: zoneToUse(p) }).format(new Date(ms));
}

/** A day as a line between messages; the year only when it is not this one. */
export function formatDay(ms: number, p: TimePrefs = prefs, now = Date.now()): string {
  const thisYear = dayOf(ms, p).slice(0, 4) === dayOf(now, p).slice(0, 4);
  return formatter(currentLang(), {
    ...(thisYear ? {} : { year: 'numeric' as const }), month: 'long', day: 'numeric', weekday: 'long', timeZone: zoneToUse(p),
  }).format(new Date(ms));
}

/** The month and day alone — a row of this year, in a column where the weekday would crowd it. */
export function formatMonthDay(ms: number, p: TimePrefs = prefs): string {
  return formatter(currentLang(), { month: 'long', day: 'numeric', timeZone: zoneToUse(p) }).format(new Date(ms));
}

const UNITS: [Intl.RelativeTimeFormatUnit, number][] = [
  ['year', 365 * 86_400_000], ['month', 30 * 86_400_000], ['day', 86_400_000], ['hour', 3_600_000], ['minute', 60_000],
];

export function formatTimestamp(ms: number, p: TimePrefs = prefs, now = Date.now()): string {
  if (p.timeDisplay === 'absolute') return formatDateTime(ms, p);
  const diff = ms - now;
  const rtf = new Intl.RelativeTimeFormat(currentLang(), { numeric: 'auto' });
  for (const [unit, size] of UNITS) {
    if (Math.abs(diff) >= size) return rtf.format(Math.round(diff / size), unit);
  }
  return rtf.format(0, 'minute');
}

/** A time as web_quvi's REST sends it: epoch ms, or text — an offset-less wall clock is the server's (KST). */
export type Stamp = string | number | null | undefined;

/** A web_quvi time as epoch ms; undefined when there is none or it does not read. */
export function stampMs(v: Stamp): number | undefined {
  if (v === null || v === undefined || v === '') return undefined;
  if (typeof v === 'number') return Number.isFinite(v) ? v : undefined;
  const text = String(v);
  const ms = new Date(/[zZ]$|[+-]\d{2}:?\d{2}$/.test(text) ? text : `${text.replace(' ', 'T')}+09:00`).getTime();
  return Number.isNaN(ms) ? undefined : ms;
}
