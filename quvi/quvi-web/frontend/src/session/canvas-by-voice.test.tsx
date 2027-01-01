// incident 2026-12-29 — of a file open in the Canvas the voice knew the name alone, so "what does this say" went to the agent or was guessed.
// boundary — it is told what the person sees there, is told apart from the conversation, and what somebody wrote into a field never is.
// Rule: QAP-C29
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { render, waitFor } from '@testing-library/react';
import { Surface } from '../voice/surface';
import { DocumentPages, type PageSpot } from './document/DocumentPages';

const page = vi.hoisted(() => ({ readPage: vi.fn(), buttonsIn: vi.fn(), markButton: vi.fn(), unmarkButton: vi.fn() }));
vi.mock('../host/pageText', async (original) => ({ ...(await original<object>()), readPage: page.readPage }));
vi.mock('../host/pageButtons', async (original) => ({ ...(await original<object>()), buttonsIn: page.buttonsIn, markButton: page.markButton, unmarkButton: page.unmarkButton }));

let surface: Surface;
beforeEach(() => {
  page.markButton.mockReset().mockResolvedValue({ disabled: false });
  page.buttonsIn.mockResolvedValue([{ no: 0, name: 'By month', disabled: false }]);
  page.readPage.mockResolvedValue({ lines: [{ text: 'Paper, 40 boxes', inView: true }], cut: false });
  surface = new Surface({ leave: () => undefined, tell: () => undefined, idle: () => true, onWalk: () => undefined, onStep: () => undefined } as never);
});
afterEach(() => { document.body.innerHTML = ''; });

const place = (el: Element, top: number, height: number) => {
  el.getBoundingClientRect = () => ({ top, bottom: top + height, height, left: 0, right: 400, width: 400 }) as DOMRect;
};
/** `inside`: what the tab in front draws. */
function stand(inside: string) {
  document.body.innerHTML = `<main><div class="chat-message-area"><p>Here is the file</p></div>
    <section class="workspace-view" data-canvas="old.txt"><p>Behind</p></section>
    <section class="workspace-view active" data-canvas="orders.txt">${inside}</section></main>`;
  document.querySelectorAll('.workspace-view').forEach((view) => place(view, 0, view.matches('.active') ? 600 : 0));
  document.querySelector<HTMLElement>('.workspace-view:not(.active)')!.style.display = 'none';
}
const run = async (tool: string, args: object = {}) => { surface.spokenTo(); return (await surface.run(tool, { ...args })).result as Record<string, any>; };

it('tells what a file shows apart from the conversation, and looks through all of it for words', async () => {
  stand('<div id="box" style="overflow-y:auto"><p>Paper sold best</p><input value="hunter2"><p>was <del style="display:inline">30</del> 40</p><p id="far">Clips sold worst</p></div>');
  place(document.getElementById('box')!, 0, 600);
  place(document.getElementById('far')!, 5_000, 20);
  const { screen } = await run('on_screen');
  expect(screen.words).toBe('Here is the file');
  expect(screen.inCanvas).toMatchObject({ name: 'orders.txt', words: { inView: expect.stringMatching(/^Paper sold best\nwas \(removed\) 30 40$/) } });
  expect(await run('on_screen', { find: 'worst' })).toMatchObject({ inCanvas: { name: 'orders.txt', found: expect.stringContaining('Clips sold worst') } });
  expect(JSON.stringify([screen, await run('on_screen', { find: 'hunter2' })])).not.toMatch(/"[^"]*hunter2[^"]*"/);
});

it('says that a picture, and a page far from the one in view, was not read', async () => {
  stand('<img alt="x.png">');
  expect((await run('on_screen')).screen.inCanvas).toEqual({ name: 'orders.txt', words: expect.stringContaining('No words can be read there') });
  stand('<div class="document-page__spot"><div class="document-page__words"><span>Pa</span><span>per</span><br><span>Clips</span></div></div><div class="document-page__spot"></div>');
  expect((await run('on_screen')).screen.inCanvas.words.inView).toBe('Paper\nClips');
  expect((await run('on_screen', { find: 'staples' })).inCanvas).toMatchObject({ onlyNear: expect.stringContaining('Only the pages near') });
});

it('says of a scan that no words can be read, though the console writes the page and the zoom above it', async () => {
  const wide = vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(600);
  const pageWith = (words: string) => async ({ holder }: PageSpot) => {
    const layer = document.createElement('div');
    layer.className = 'document-page__words';
    layer.innerHTML = words;
    holder.replaceChildren(document.createElement('canvas'), layer);
  };
  const open = async (words: string) => {
    const view = render(<main><section className="workspace-view active" data-canvas="scan.pdf">
      <style>{'.document-pages { padding: 0; }'}</style>
      <DocumentPages title="scan" total={1} sizeOf={() => ({ width: 100, height: 140 })} draw={pageWith(words)} /></section></main>);
    place(view.container.querySelector('section')!, 0, 600);
    await waitFor(() => expect(view.container.querySelector('.document-page__words')).not.toBeNull());
    return view;
  };
  const scan = await open('');
  expect(scan.getByTestId('document-page').textContent).not.toBe('');
  expect((await run('on_screen')).screen.inCanvas).toEqual({ name: 'scan.pdf', words: expect.stringContaining('No words can be read there') });
  expect((await run('on_screen', { find: 'total' })).inCanvas).toEqual({ name: 'scan.pdf', error: expect.stringContaining('No words can be read there') });
  scan.unmount();
  await open('<span>Paper</span>');
  expect((await run('on_screen')).screen.inCanvas.words.inView).toBe('Paper');
  wide.mockRestore();
});

// Rule: QAP-C31
it('reads a page in its frame, and marks its button without pressing it', async () => {
  stand('<iframe title="orders"></iframe>');
  expect((await run('on_screen')).screen.inCanvas).toMatchObject({ name: 'orders.txt', words: { inView: 'Paper, 40 boxes' } });
  expect(await run('ready_button', { name: 'by month' })).toMatchObject({ marked: true, ready: false, button: { name: 'By month', about: 'orders.txt', inCanvas: true } });
  page.readPage.mockResolvedValue(null);
  expect((await run('on_screen')).screen.inCanvas.words).toContain('could not be read');
});

it('reads what is open beside a room the same way, without the bar above it', async () => {
  const beside = (inside: string) => {
    document.body.innerHTML = `<main><p>See the page</p><aside data-beside="stock.html"><header class="cv-turn-head"><b>stock.html</b></header>${inside}</aside></main>`;
    place(document.querySelector('aside')!, 0, 600);
  };
  beside('<iframe title="stock"></iframe>');
  expect((await run('on_screen')).screen.inCanvas).toMatchObject({ name: 'stock.html', words: { inView: 'Paper, 40 boxes' } });
  expect(await run('ready_button', { name: 'by month' })).toMatchObject({ marked: true, ready: false, button: { name: 'By month', about: 'stock.html' } });
  beside('<img alt="x.png">');
  const { screen } = await run('on_screen');
  expect(screen.words).toBe('See the page');
  expect(screen.inCanvas.words).toContain('No words can be read there');
});
