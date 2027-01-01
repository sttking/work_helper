import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { App } from '../App';
import { setPersonalPrefs } from '../personal/prefs';
import type { SettingsResponse } from '../settings/api';
import { announceSessionsChanged } from '../session/api';
import type { SessionSummary } from '../session/types';
import { setTimePrefs } from '../time';
import { formatRunTime, foundIn, readDown, searchTermOf } from './history';

// refactor-safety — the work pane's list behaves as web_quvi chat-history.js does: pages of 20 read as the body scrolls to its end;
// the search goes to the server from 2 characters, 300ms after typing, with a
// hint below 2; a late answer to an earlier search does not overwrite the newer one; a list it could not read is not drawn as
// "no history".

const row = (n: number, extra: Partial<SessionSummary> = {}): SessionSummary =>
  ({ id: `c${n}`, title: `conversation ${n}`, state: 'idle', updatedAt: 10_000 - n, ...extra });

let all: SessionSummary[];
let urls: string[];
let hold: ((url: string) => Promise<void> | undefined) | null;
let fail: ((url: string) => boolean) | null;
let listStream: ReadableStreamDefaultController<Uint8Array> | null;
let streamsOpened: number;

function page(url: string): { items: SessionSummary[]; next?: string } {
  const q = new URL(url, 'http://x').searchParams;
  const search = (q.get('search') ?? '').toLowerCase();
  const limit = Number(q.get('limit') ?? 30);
  const matched = all.filter((c) => `${c.title ?? ''}\n${c.task ?? ''}`.toLowerCase().includes(search));
  const from = q.get('cursor') ? matched.findIndex((c) => c.id === q.get('cursor')) + 1 : 0;
  const own = matched.slice(from, from + limit);
  // The server's first page carries the pinned rows that fall outside it; `next` stays with the page's own last row.
  const items = from === 0 && !search ? [...own, ...matched.slice(limit).filter((c) => c.pinned)] : own;
  return from + limit < matched.length ? { items, next: own[own.length - 1].id } : { items };
}

beforeEach(() => {
  all = [];
  urls = [];
  hold = null;
  fail = null;
  listStream = null;
  streamsOpened = 0;
  window.history.replaceState(null, '', '/');
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  // The person turned the default chat off: `/` is a new conversation with the list open beside it.
  setPersonalPrefs({ settings: {}, applied: { defaultChat: 'off' } } as unknown as SettingsResponse);
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.startsWith('/api/sessions?')) {
      urls.push(url);
      const body = page(url);
      await hold?.(url);
      if (fail?.(url)) return new Response(JSON.stringify({ code: 'not.ready', message: 'not ready' }), { status: 503, headers: { 'Content-Type': 'application/json' } });
      return new Response(JSON.stringify(body), { status: 200 });
    }
    if (url === '/api/sessions/stream') {
      streamsOpened++;
      return new Response(new ReadableStream<Uint8Array>({ start(controller) { listStream = controller; } }), { status: 200 });
    }
    if (url.endsWith('/stream')) return new Response(new ReadableStream(), { status: 200 });
    const body = url === '/api/apps' ? { items: [] } : url === '/health' ? { status: 'UP' } : {};
    return new Response(JSON.stringify(body), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const rows = () => [...document.querySelectorAll('.work-row')].map((el) => (el as HTMLElement).dataset.sessionId);
const hint = () => document.querySelector('.work-pane__hint');

function scrollToEnd() {
  const body = screen.getByTestId('work-list');
  Object.defineProperty(body, 'scrollHeight', { configurable: true, value: 1000 });
  Object.defineProperty(body, 'clientHeight', { configurable: true, value: 500 });
  body.scrollTop = 410;
  fireEvent.scroll(body);
}

function search(value: string) {
  fireEvent.change(screen.getByLabelText('Search titles and handed-over work'), { target: { value } });
}

describe('pages', () => {
  test('reads 20 at a time as the body reaches its end, and stops when all is loaded', async () => {
    all = Array.from({ length: 45 }, (_, i) => row(i));
    render(<App />);
    await screen.findByTestId('work-c0');
    expect(urls).toEqual(['/api/sessions?limit=20']);
    expect(rows()).toHaveLength(20);

    scrollToEnd();
    await screen.findByTestId('work-c39');
    expect(urls[1]).toBe('/api/sessions?limit=20&cursor=c19');

    scrollToEnd();
    await screen.findByTestId('work-c44');
    expect(rows()).toHaveLength(45);

    scrollToEnd();
    expect(urls).toHaveLength(3);
  });

  test('a short scroll that stays above the last tenth reads nothing more', async () => {
    all = Array.from({ length: 25 }, (_, i) => row(i));
    render(<App />);
    await screen.findByTestId('work-c0');
    const body = screen.getByTestId('work-list');
    Object.defineProperty(body, 'scrollHeight', { configurable: true, value: 1000 });
    Object.defineProperty(body, 'clientHeight', { configurable: true, value: 500 });
    body.scrollTop = 300;
    fireEvent.scroll(body);
    expect(urls).toHaveLength(1);
  });

  // incident — 2026-12 (#12490): a signal re-read only the first page, so a conversation further down kept its old title, or stayed
  // after it was deleted, until a reload.
  describe('a change below the first page', () => {
    const titleOf = (id: string) => screen.getByTestId(`work-${id}`).textContent;
    const openTwoPages = async () => {
      all = Array.from({ length: 50 }, (_, i) => row(i));
      render(<App />);
      await screen.findByTestId('work-c0');
      scrollToEnd();
      await screen.findByTestId('work-c39');
      await waitFor(() => expect(listStream).not.toBeNull());
    };
    const change = () => {
      all = all.filter((c) => c.id !== 'c31').map((c) => (c.id === 'c30' ? { ...c, title: 'renamed elsewhere' } : c));
    };

    test('shows on a changed signal, and scrolling goes on from where it was', async () => {
      await openTwoPages();
      change();
      listStream!.enqueue(new TextEncoder().encode(`data: ${JSON.stringify({ type: 'session.changed', sessionId: 'c30' })}\n\n`));
      await waitFor(() => expect(titleOf('c30')).toBe('renamed elsewhere'), { timeout: 5000 });
      expect(rows()).not.toContain('c31');

      scrollToEnd();
      await screen.findByTestId('work-c49');
      expect(rows()).toEqual(all.map((c) => c.id));
    });

    test('shows once a dropped stream is back', async () => {
      await openTwoPages();
      change();
      listStream!.close();
      await waitFor(() => expect(streamsOpened).toBe(2), { timeout: 5000 });
      await waitFor(() => expect(titleOf('c30')).toBe('renamed elsewhere'), { timeout: 5000 });
      expect(rows()).not.toContain('c31');
    });
  });

  test('an old pinned row on the first page neither hides the rows above it nor deepens each re-read', async () => {
    all = Array.from({ length: 60 }, (_, i) => row(i, i === 55 ? { pinned: true } : {}));
    render(<App />);
    await screen.findByTestId('work-c0');
    scrollToEnd();
    await screen.findByTestId('work-c39');
    const before = rows();
    for (let i = 0; i < 2; i++) {
      await act(async () => {
        announceSessionsChanged();
        await new Promise((r) => setTimeout(r, 20));
      });
      expect(rows()).toEqual(before);
      expect(urls.at(-1)).toBe('/api/sessions?limit=40');
    }
  });

  test('a list read again keeps the pages read further down', async () => {
    all = Array.from({ length: 30 }, (_, i) => row(i));
    render(<App />);
    await screen.findByTestId('work-c0');
    scrollToEnd();
    await screen.findByTestId('work-c29');

    // c25 gets a new message and moves to the top
    all = [row(25, { updatedAt: 20_000 }), ...all.filter((c) => c.id !== 'c25')];
    await act(async () => {
      announceSessionsChanged();
      await new Promise((r) => setTimeout(r, 20));
    });
    expect(rows()).toEqual(['c25', ...Array.from({ length: 30 }, (_, i) => `c${i}`).filter((id) => id !== 'c25')]);
  });
});

describe('search', () => {
  test('one character shows the hint and asks nothing; two ask the server after the pause', async () => {
    all = [row(1, { title: 'Monthly close' }), row(2, { title: 'stock turnover' })];
    render(<App />);
    await screen.findByTestId('work-c1');
    expect(hint()).toBeNull();

    search('m');
    expect(hint()?.textContent).toBe('Type at least 2 characters to search');
    await new Promise((r) => setTimeout(r, 350));
    expect(urls).toHaveLength(1);

    search('mo');
    expect(hint()).toBeNull();
    await waitFor(() => expect(urls).toContain('/api/sessions?limit=20&search=mo'));
    await waitFor(() => expect(rows()).toEqual(['c1']));
  });

  test('no match says so, and clearing brings the whole list back', async () => {
    all = [row(1), row(2)];
    render(<App />);
    await screen.findByTestId('work-c1');
    search('zz');
    expect(await screen.findByText('No matching work.')).toBeTruthy();

    fireEvent.change(screen.getByLabelText('Search titles and handed-over work'), { target: { value: '' } });
    await waitFor(() => expect(rows()).toEqual(['c1', 'c2']));
  });

  test('a row shows where it matched: in its title, or else in the work handed over', async () => {
    all = [
      row(1, { title: 'Visitors by weekday for every shop and the ones low on Stock', task: 'count the stock' }),
      row(2, { title: 'Weekly check', task: 'List the beans whose stock is under ten days' }),
      row(3, { title: 'stock turnover' }),
    ];
    render(<App />);
    await screen.findByTestId('work-c1');
    expect(document.querySelector('mark')).toBeNull();
    expect(screen.queryByTestId('work-task-c2')).toBeNull();

    search('stock');
    await waitFor(() => expect(document.querySelectorAll('.work-row mark')).toHaveLength(3));
    const title = screen.getByTestId('work-c1');
    expect(title.textContent).toBe('…ones low on Stock');
    expect(title.querySelector('mark')?.textContent).toBe('Stock');
    expect([title.title, title.getAttribute('aria-label')]).toEqual([all[0].title, all[0].title]);
    expect(screen.queryByTestId('work-task-c1')).toBeNull();

    expect(screen.getByTestId('work-c2').textContent).toBe('Weekly check');
    const task = screen.getByTestId('work-task-c2');
    expect(task.textContent).toBe('Handed over: …whose stock is under ten days');
    expect(task.title).toBe(all[1].task);
    expect(screen.getByTestId('work-c3').textContent).toBe('stock turnover');

    search('');
    await waitFor(() => expect(document.querySelector('mark')).toBeNull());
    expect(screen.getByTestId('work-c1').textContent).toBe(all[0].title);
  });

  test('a late answer to an earlier search does not overwrite the newer one', async () => {
    all = [row(1, { title: 'alpha one' }), row(2, { title: 'alpha two' })];
    render(<App />);
    await screen.findByTestId('work-c1');

    let release!: () => void;
    hold = (url) => (url.includes('search=alpha+o') ? new Promise<void>((r) => { release = r; }) : undefined);
    search('alpha o');
    await waitFor(() => expect(urls.some((u) => u.includes('search=alpha+o'))).toBe(true));
    fireEvent.change(screen.getByLabelText('Search titles and handed-over work'), { target: { value: 'alpha tw' } });
    await waitFor(() => expect(rows()).toEqual(['c2']));

    await act(async () => {
      release();
      await new Promise((r) => setTimeout(r, 20));
    });
    expect(rows()).toEqual(['c2']);
  });
});

test('a list it could not read says so with a retry, not "no history"', async () => {
  all = [row(1)];
  fail = () => true;
  render(<App />);
  expect(await screen.findByText('Could not load your conversations.')).toBeTruthy();
  expect(screen.queryByText('No conversations yet')).toBeNull();

  fail = null;
  fireEvent.click(screen.getByText('Retry'));
  expect(await screen.findByTestId('work-c1')).toBeTruthy();
});

describe('helpers', () => {
  test('reading down past what the server gives at once goes on by its cursor, each row once', async () => {
    const asked: [number, string | undefined][] = [];
    const got = await readDown(240, async (limit, cursor) => {
      asked.push([limit, cursor]);
      return cursor === undefined ? { items: [row(1), row(9, { pinned: true })], next: 'c1' } : { items: [row(2), row(9)], next: 'c9' };
    });
    expect(asked).toEqual([[200, undefined], [40, 'c1']]);
    expect(got).toEqual({ items: [row(1), row(9, { pinned: true }), row(2)], next: 'c9' });
  });

  test('reading down stops where the list ends', async () => {
    const read = vi.fn(async () => ({ items: [row(1)] }));
    expect(await readDown(400, read)).toEqual({ items: [row(1)] });
    expect(read).toHaveBeenCalledTimes(1);
  });

  test('the search term ignores spaces at the ends and anything shorter than 2', () => {
    expect(searchTermOf('  a ')).toEqual({ term: '', tooShort: true });
    expect(searchTermOf(' ab ')).toEqual({ term: 'ab', tooShort: false });
    expect(searchTermOf('   ')).toEqual({ term: '', tooShort: false });
  });

  test('the match is found as typed, whatever its case, and the words before it are cut only when it would not be seen', () => {
    expect(foundIn('남은 재고 비교', '재고', 28, 14)).toEqual({ before: '남은 ', hit: '재고', after: ' 비교' });
    expect(foundIn('원두 종류별 판매량과 남은 재고 비교', '재고', 28, 14)).toEqual({ before: '…판매량과 남은 ', hit: '재고', after: ' 비교' });
    expect(foundIn('a'.repeat(40) + 'STOCK', 'stock', 28, 14)).toEqual({ before: `…${'a'.repeat(14)}`, hit: 'STOCK', after: '' });
    expect(foundIn('İİİ 100% (a+b)', '(A+B)', 28, 14)).toEqual({ before: 'İİİ 100% ', hit: '(a+b)', after: '' });
    expect(foundIn('100 percent', '100%', 28, 14)).toBeNull();
    expect(foundIn('anything', '', 28, 14)).toBeNull();
  });

  test('the opening time is month/day hour:minute in the zone the person pinned', () => {
    setTimePrefs({ timeDisplay: 'absolute', clock: '12h', timeZone: 'America/Los_Angeles' });
    try {
      expect(formatRunTime(Date.parse('2026-11-05T08:23:00Z'))).toBe('11/5 00:23');
    } finally {
      setTimePrefs({ timeDisplay: 'absolute', clock: '24h' });
    }
    expect(formatRunTime(undefined)).toBe('');
  });
});
