// Purpose: invariant — the card that attaches a Tool Screen draws the page with the previewed result while it waits and not after, and a
// preview that cannot be read or drawn leaves the card answerable and is not told as a failure of the attached screen.
import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { SCREEN_ERROR } from '../host/attachedScreen';
import { ConfirmationCard } from './ConfirmationCard';
import type { ConfirmationEntry } from './types';

const api = vi.hoisted(() => ({ readToolScreen: vi.fn(), reportToolScreenFailure: vi.fn(), handToolScreen: vi.fn() }));
vi.mock('../host/toolScreen', async (original) => ({ ...(await original<object>()), ...api }));

const card: ConfirmationEntry = {
  type: 'confirmation', id: 'conf-9', tool: 'EditSettings', summary: ['Set erp/ListOrders'], expiresAt: 1790000600000, state: 'waiting',
  origin: 'declared', changes: [{ target: 'Tool Screen', from: '(none)', to: 'orders.html' }],
  preview: { sessionId: 's-1', workflowId: 'w-1', callId: 'preview-1' },
};
const drawn = { server: 'erp', tool: 'ListOrders', version: 0, input: {}, html: '<p>orders</p>', content: [{ type: 'text', text: '2 orders' }] };
const show = (c: ConfirmationEntry) => render(<ConfirmationCard sessionId="other" confirmation={c} onDecide={async () => []} />);

beforeEach(() => {
  api.readToolScreen.mockReset().mockResolvedValue(drawn);
  api.handToolScreen.mockReset().mockResolvedValue('/api/canvas-frames/t1');
  api.reportToolScreenFailure.mockReset();
});
afterEach(cleanup);

test('the page is read from where the card says and opened in the frame', async () => {
  const { container } = show(card);

  await waitFor(() => expect(container.querySelector('iframe')?.getAttribute('src')).toBe('/api/canvas-frames/t1'));
  expect(api.readToolScreen).toHaveBeenCalledWith('s-1', 'w-1', 'preview-1', false);
  expect(api.handToolScreen.mock.calls[0].slice(0, 3)).toEqual(['s-1', 'w-1', 'preview-1']);
  expect(container.querySelector('iframe')!.getAttribute('sandbox')).toBe('allow-scripts');
});

test('a card that no longer waits reads and draws nothing', () => {
  const { container } = show({ ...card, state: 'approved' });

  expect(container.querySelector('iframe')).toBeNull();
  expect(api.readToolScreen).not.toHaveBeenCalled();
});

test('a page whose script fails gives way to the result, tells nobody and leaves the card answerable', async () => {
  const { container } = show(card);
  await waitFor(() => expect(container.querySelector('iframe')?.getAttribute('src')).toBeTruthy());
  const event = new Event('message');
  Object.defineProperties(event, {
    source: { value: container.querySelector('iframe')!.contentWindow }, data: { value: { jsonrpc: '2.0', method: SCREEN_ERROR } },
  });
  act(() => { window.dispatchEvent(event); });

  expect(container.querySelector('iframe')).toBeNull();
  expect(container.querySelector('pre')!.textContent).toBe('2 orders');
  expect(api.reportToolScreenFailure).not.toHaveBeenCalled();
  expect((screen.getByTestId('confirm-run') as HTMLButtonElement).disabled).toBe(false);
});

test('words the page says itself give way to the shorter ones only while the page stands', async () => {
  const said: ConfirmationEntry = { ...card, changes: undefined, summary: ['acme', 'opened by lee'], preview: { ...card.preview!, summary: ['acme', 'app 12'] } };
  const words = (container: HTMLElement) => [...container.querySelectorAll('.cv-confirm-lead, .cv-confirm-summary li')].map((li) => li.textContent);
  const { container, rerender } = show(said);
  await waitFor(() => expect(container.querySelector('iframe')?.getAttribute('src')).toBeTruthy());
  expect(words(container)).toEqual(['acme', 'app 12']);
  rerender(<ConfirmationCard sessionId="other" confirmation={{ ...said, state: 'approved', preview: undefined }} onDecide={async () => []} />);
  expect(words(container)).toEqual(['acme', 'opened by lee']);
  cleanup();

  api.readToolScreen.mockResolvedValue(null);
  const unread = show(said).container;
  await waitFor(() => expect(words(unread)).toEqual(['acme', 'opened by lee']));
});

test('a preview this person cannot read is said so', async () => {
  api.readToolScreen.mockResolvedValue(null);
  show(card);

  expect((await screen.findByRole('alert')).textContent).toMatch(/\S/);
  expect((screen.getByTestId('confirm-run') as HTMLButtonElement).disabled).toBe(false);
});

test('the card widens to the whole window and back without loading the page again, and the answer stands on it all along', async () => {
  const pick: ConfirmationEntry = {
    ...card, changes: undefined, summary: ['목록의 이름에 폭을 돌려준다', '[app #12](https://github.com/acme/app/pull/12)'],
    form: { properties: { pick: { type: 'string', title: '어느 화면이 나은가요?', oneOf: [{ const: 'A', title: '지금' }, { const: 'B', title: '제안' }] } }, required: ['pick'] },
  };
  const { container } = show(pick);
  const wide = () => screen.getByTestId('confirm-conf-9').hasAttribute('data-wide');
  const press = await screen.findByTestId('confirm-preview-wide');
  expect(wide()).toBe(false);

  act(() => press.click());
  expect(wide()).toBe(true);
  expect(screen.getByTestId('confirm-answer-B')).toBeTruthy();
  act(() => { window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' })); });
  expect(wide()).toBe(false);
  expect(api.readToolScreen).toHaveBeenCalledTimes(1);
  expect(container.querySelector('.cv-confirm-summary a')!.textContent).toBe('app #12');
});
