import { afterEach, expect, it, vi } from 'vitest';
import type { Page } from '../voice/page';
import { Surface } from '../voice/surface';
import { findWords, pageWords, readPage, type PageText } from './pageText';

// incident - a person stood before an app and asked the voice when a talk was, and it said that it could not read the app: only an app
// that tells of itself was heard. Every app's words are read, and an app that cannot be read is told as unread, never as empty.
// Rule: QAP-C21

const page = (...lines: string[]): PageText => ({ lines: lines.map((text) => ({ text: text.replace(/^~/, ''), inView: !text.startsWith('~') })), cut: false });
const surface = new Surface({ tell: vi.fn(), idle: () => true, leave: () => false, onWalk: vi.fn(), onStep: vi.fn() });
const app = (read: Page['read']): Page => ({ id: 'rounds', name: 'Rounds', state: () => null, tools: () => null, read });
afterEach(() => { surface.show(null); document.body.innerHTML = ''; });

it('gives the voice the words of an app that tells nothing of itself', async () => {
  surface.show(app(async () => page('# Rounds', 'Round 2 | 16:00 today', '~Round 9 | in March')));
  expect(await surface.run('on_screen', {})).toMatchObject({ looks: true, result: { app: { words: { inView: '# Rounds\nRound 2 | 16:00 today', scrolledAwayOrCovered: 'Round 9 | in March' } } } });
  expect(await surface.run('on_screen', { find: 'in march' })).toMatchObject({ result: { app: 'Rounds', found: expect.stringContaining('Round 9 | in March') } });
});

it('says that an app could not be read, so that nothing is made up', async () => {
  for (const read of [async () => null, async () => { throw new Error('gone'); }]) {
    surface.show(app(read));
    expect(await surface.run('on_screen', {})).toMatchObject({ result: { app: { words: expect.stringContaining('could not be read') } } });
    expect(await surface.run('on_screen', { find: 'x' })).toMatchObject({ result: { error: expect.stringContaining('could not be read') } });
  }
});

it('says that there is more than it told, and finds it', () => {
  const long = page(...Array.from({ length: 2_000 }, (_, i) => `row ${i} of the list`));
  const told = pageWords(long);
  expect(String(told.inView).length).toBeLessThanOrEqual(6_000);
  expect(told.more).toContain('find');
  expect(findWords(long, 'row 1987 of')).toEqual({ found: Array.from({ length: 7 }, (_, i) => `row ${1984 + i} of the list`).join('\n') });
  expect(findWords(page('Kim | 16:00', 'x', 'x', 'x', 'x', 'x', 'x', 'x', 'Lee | room'), 'Lee 16:00').found).toBe('Kim | 16:00\nx\nx\nx\n...\nx\nx\nx\nLee | room');
  expect(findWords({ ...long, cut: true }, 'no such thing').more).toBeDefined();
});

it('asks the frame itself, tells it what of it is on the screen, and takes no more than lines of words from it', async () => {
  const frame = document.body.appendChild(document.createElement('iframe'));
  frame.getBoundingClientRect = () => ({ left: 200, top: -50 }) as DOMRect;
  const asked = vi.fn();
  vi.spyOn(frame.contentWindow!, 'postMessage').mockImplementation(((message: unknown, _to: string, [port]: MessagePort[]) => {
    asked(message);
    port.postMessage({ lines: [['seen', 1], ['far', 0], [7, 1], 'no'], cut: 'yes', more: '<b>' });
  }) as never);
  expect(await readPage(frame)).toEqual({ lines: [{ text: 'seen', inView: true }, { text: 'far', inView: false }], cut: false });
  expect(asked).toHaveBeenCalledWith({ type: 'quring-read-page', seen: { left: -200, top: 50, right: window.innerWidth - 200, bottom: window.innerHeight + 50 } });
  expect(await readPage(null)).toBeNull();
});
