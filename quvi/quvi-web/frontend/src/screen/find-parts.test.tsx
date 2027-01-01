// invariant — where the parts of the screens draw them, a key shown once is no code to go back to, and a picture of the conversation counts
// as one before it was read.
// Rule: QAP-C39
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { SecretCardScreen } from '../secretcard/SecretCardScreen';
import { PictureFile } from '../session/PictureFile';
import { endFind, find, KINDS } from './find';
import { drawsAll } from './find.fixture';

const json = (body: unknown) => new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } });

beforeEach(() => {
  drawsAll();
  // Large enough to be no icon.
  vi.spyOn(Element.prototype, 'getBoundingClientRect').mockReturnValue({ top: 0, bottom: 200, left: 0, right: 200, width: 200, height: 200 } as DOMRect);
});
afterEach(async () => {
  await endFind();
  cleanup();
  window.history.replaceState(null, '', '/');
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

test('asked for the code that stood there, a key a card issued is not it', async () => {
  window.history.replaceState(null, '', '/quvi-bot/secret-card?card=eyJqIjoiMSJ9.tag');
  vi.stubGlobal('fetch', vi.fn(async (url: string) => json(url === '/api/auth/token' ? { accessToken: 'tok', expiresIn: 300 } : url === '/api/secret-cards/apply'
    ? { result: {}, issued: [{ name: 'code', value: 'qk_live_issued_once' }] }
    : { answered: false, card: { card: { tool: 'EditResources', versionId: 7, arguments: { area: 'signupCodes', op: 'add' } }, targets: ['Code'] } })));
  render(<main><SecretCardScreen /></main>);
  await screen.findByTestId('secret-card-card');
  fireEvent.click(screen.getByRole('button', { name: 'Apply' }));
  await screen.findByTestId('secret-card-issued');
  expect(document.querySelector('main pre')!.textContent).toBe('qk_live_issued_once');
  for (const kind of KINDS) expect(JSON.stringify(await find('', false, kind))).not.toContain('qk_live_issued_once');
  expect((await find('', false, 'code')).kind).toBe('none');
});

test('a picture that was not near the screen yet, by its name too', async () => {
  vi.stubGlobal('IntersectionObserver', class { observe() {} disconnect() {} });
  const read = vi.fn(async () => new Response(''));
  render(<main><PictureFile name="outputs/chart.png" size={1000} source="a" read={read} onOpen={() => undefined}><i>the file</i></PictureFile></main>);
  expect(await find('', false, 'picture')).toMatchObject({ kind: 'ok', found: { count: 1, at: 1, line: 'chart.png' } });
  expect(await find('chart', false, 'picture')).toMatchObject({ kind: 'ok', found: { count: 1 } });
  expect((await find('people', false, 'picture')).kind).toBe('none');
  expect(read).not.toHaveBeenCalled();
});
