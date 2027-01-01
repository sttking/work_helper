import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Button } from '../components/Button';
import { ToolFailed } from '../host/appData';
import { LoadFailed, Loading } from '../components/Loading';
import { showAlert } from '../components/Toast';
import { t } from '../i18n';
import { formatDateTime, useTimePrefs } from '../time';
import { stampMs, type Page, type Stamp } from './mineApi';

/** The sentence a failed call is shown as — quvi-data's own when it wrote one. */
export function sentenceOf(e: unknown): string {
  return e instanceof ToolFailed && e.said !== '' ? e.said : t('settings.mine.loadFailed');
}

/** A web_quvi time in the person's own clock and zone; '' when there is none. */
export function useWhen(): (v: Stamp) => string {
  const time = useTimePrefs();
  return (v) => {
    const ms = stampMs(v);
    return ms === undefined ? '' : formatDateTime(ms, time);
  };
}

export interface Paged<T> {
  rows: T[] | null;
  total: number;
  error: string | null;
  busy: boolean;
  more: () => void;
  /** Reads the first page again — after a write changed what the list holds. */
  reload: () => void;
}

/**
 * A list quvi hands out a page (0-based) at a time: the first page on mount — or `first`, when the caller already read it —
 * and `more` appends the next. A page that comes back empty ends the list even when `total` says otherwise, so the 「더 보기」
 * never spins on a count that drifted.
 */
export function usePaged<T>(read: (page: number) => Promise<Page<T>>, first?: Page<T>): Paged<T> {
  const [rows, setRows] = useState<T[] | null>(first?.rows ?? null);
  const [total, setTotal] = useState(first?.total ?? 0);
  const held = useRef(first !== undefined);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const page = useRef(0);
  const readRef = useRef(read);
  readRef.current = read;

  useEffect(() => {
    if (held.current) return undefined;
    let live = true;
    readRef.current(0).then((first) => {
      if (!live) return;
      setRows(first.rows);
      setTotal(first.total);
    }, (e: unknown) => {
      if (live) setError(sentenceOf(e));
    });
    return () => { live = false; };
  }, []);

  function more() {
    if (rows === null || busy) return;
    setBusy(true);
    readRef.current(page.current + 1).then((next) => {
      page.current += 1;
      setRows([...rows, ...next.rows]);
      setTotal(next.rows.length > 0 ? next.total : rows.length);
    }, (e: unknown) => {
      showAlert(t('settings.mine.moreFailed', { detail: sentenceOf(e) }), 'error');
    }).finally(() => setBusy(false));
  }

  function reload() {
    readRef.current(0).then((first) => {
      page.current = 0;
      setRows(first.rows);
      setTotal(first.total);
      setError(null);
    }, (e: unknown) => setError(sentenceOf(e)));
  }

  return { rows, total, error, busy, more, reload };
}

/** The slot a list or detail is read into: waiting, quvi-data's sentence, or the body. */
export function Slot({ error, ready, children }: { error: string | null; ready: boolean; children: ReactNode }) {
  if (error !== null) return <LoadFailed detail={error} />;
  if (!ready) return <Loading />;
  return <>{children}</>;
}

/** 「더 보기」 under a list that is not all shown. */
export function MoreButton({ shown, total, busy, onMore }: { shown: number; total: number; busy: boolean; onMore: () => void }) {
  if (shown >= total) return null;
  return (
    <Button variant="dark" size="sm" full busy={busy} className="st-more" data-testid="mine-more" onClick={onMore}>
      {t('part.showMoreCount', { count: total - shown })}
    </Button>
  );
}

export function BackButton({ label, onClick }: { label: string; onClick: () => void }) {
  return <Button variant="ghost" size="sm" className="st-back" data-testid="mine-back" onClick={onClick}>← {label}</Button>;
}

/** A row of a list that opens its detail — the whole row is the door, from the keyboard too. */
export function rowPress(open: () => void) {
  return {
    role: 'button' as const,
    tabIndex: 0,
    onClick: open,
    onKeyDown: (ev: { key: string; preventDefault: () => void }) => {
      if (ev.key === 'Enter' || ev.key === ' ') {
        ev.preventDefault();
        open();
      }
    },
  };
}
