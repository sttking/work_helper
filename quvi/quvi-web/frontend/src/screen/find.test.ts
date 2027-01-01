// invariant — what is found is counted over the page and the frames as one, told as the frames' data and never more, and what the person
// typed, a value shown once or the asking itself is no find. What is marked and gone to is seen in a real browser (e2e/find.mjs).
// Rule: QAP-C39
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { endFind, find, step } from './find';
import { drawsAll } from './find.fixture';

beforeEach(() => {
  drawsAll();
  Object.defineProperty(HTMLElement.prototype, 'isContentEditable', { configurable: true, get(this: HTMLElement) { return this.getAttribute('contenteditable') === 'true'; } });
});
afterEach(async () => {
  await endFind();
  document.body.innerHTML = '';
  vi.restoreAllMocks();
});

test('finds over marks inside a line and without regard to spaces or case, but never from one line into the next', async () => {
  document.body.innerHTML = '<main><p>Gwangju <b>BA</b>nk</p><p>gwangju</p><p>bank</p></main><p>gwangju bank</p>';
  expect(await find('gwangjubank')).toEqual({ kind: 'ok', found: { words: 'gwangjubank', count: 1, at: 1, where: 'page', line: 'Gwangju BAnk' } });
});

test('what the person typed and what is kept out are neither found nor told beside a find', async () => {
  document.body.innerHTML = '<main><textarea>key</textarea><div contenteditable="true">key</div><p data-find="off">key 1234</p><p>key <span data-find="off">1234</span></p></main>';
  const did = await find('key');
  expect(did.kind === 'ok' && [did.found.count, did.found.line]).toEqual([1, 'key']);
});

test('asked in the conversation, the asking and what came since are no find', async () => {
  document.body.innerHTML = '<main><div class="chat-message-area"><div data-row="1"><p>sales</p></div><div data-row="2"><div class="message-user">find sales</div></div><div data-row="3">looking for sales</div></div></main>';
  const asked = await find('sales', true);
  expect(asked.kind === 'ok' && asked.found.count).toBe(1);
  expect(document.querySelector('[data-row="2"]')!.hasAttribute('data-find')).toBe(false);
  const said = await find('sales');
  expect(said.kind === 'ok' && said.found.count).toBe(3);
});

test('next and previous come round, and with nothing looked for there is no next', async () => {
  document.body.innerHTML = '<main><p>a1</p><p>a2</p><p>a3</p></main>';
  expect(await step(1)).toEqual({ kind: 'not-here' });
  await find('a');
  const at = async (by: 1 | -1) => { const did = await step(by); return did.kind === 'ok' ? did.found.at : null; };
  expect([await at(-1), await at(1), await at(1), await at(1)]).toEqual([3, 1, 2, 3]);
  expect((await find('nowhere')).kind).toBe('none');
  expect(await step(1)).toEqual({ kind: 'not-here' });
});

test('a kind of place is counted whole, by what it holds when that was said, and icons are no pictures', async () => {
  const wide = vi.spyOn(Element.prototype, 'getBoundingClientRect').mockImplementation(function (this: Element) {
    const size = Number(this.getAttribute('width') ?? 100);
    return { top: 0, bottom: size, left: 0, right: size, width: size, height: size } as DOMRect;
  });
  document.body.innerHTML = '<main><table><tr><td>sales<table><tr><td>inner</td></tr></table></td></tr></table><table><tr><td>people</td></tr></table>'
    + '<img width="20" alt="icon"><img width="200" alt="chart"><div data-find="off"><table><tr><td>sales</td></tr></table></div></main>';
  const count = async (kind: 'table' | 'picture' | 'code', words = '') => (await find(words, false, kind) as { found: { count: number } }).found.count;
  expect([await count('table'), await count('table', 'people'), await count('picture'), await count('code')]).toEqual([2, 1, 1, 0]);
  wide.mockRestore();
});
