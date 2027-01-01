// Purpose: invariant — a card that changes a picture draws the current one beside the new one as images only, never as a document;
// the person can put another picture there by choosing, dropping or pasting it, a refused one is told on the card, a card that
// asks for a picture cannot be approved without one, and the approval names the picture the card shows.
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { FIRST_PICTURES } from '../components/Logo';
import { ApiError } from './api';
import { ConfirmationCard } from './ConfirmationCard';
import type { ConfirmationEntry } from './types';

const api = vi.hoisted(() => ({ readCardPicture: vi.fn(), putCardPicture: vi.fn() }));
vi.mock('./api', async (original) => ({ ...(await original<object>()), ...api }));

const card: ConfirmationEntry = {
  type: 'confirmation', id: 'conf-edit-10', tool: 'EditSettings', summary: ['Change'], expiresAt: 1790000600000, state: 'waiting', origin: 'declared',
  changes: [
    { target: 'productName', from: 'Old', to: 'Acme' },
    { target: 'mark', from: 'mark-1.png', to: 'icon.svg', picture: { field: 'mark', now: 'mark-1.png', pick: 'given' } },
    { target: 'favicon', from: '(none)', to: '(pick)', picture: { field: 'favicon', pick: 'wanted' } },
  ],
};
const file = (name: string) => new File(['<svg/>'], name, { type: 'image/svg+xml' });
const onDecide = vi.fn();
const show = (c: ConfirmationEntry = card) => render(<ConfirmationCard sessionId="s-1" confirmation={c} onDecide={onDecide} onAmend={() => undefined} />);
const srcs = (field: string) => [...screen.getByTestId(`confirm-picture-${field}`).querySelectorAll('img')].map((i) => i.getAttribute('src'));
const run = () => screen.getByTestId('confirm-run') as HTMLButtonElement;

let made = 0;
beforeEach(() => {
  made = 0;
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: () => `blob:${++made}`, revokeObjectURL: () => undefined }));
  api.readCardPicture.mockReset().mockResolvedValue(new Blob(['<svg/>'], { type: 'image/svg+xml' }));
  api.putCardPicture.mockReset().mockImplementation(async (_s: string, _c: string, _f: string, f: File) => `${f.name} (1)`);
  onDecide.mockReset().mockResolvedValue([]);
});
afterEach(cleanup);

test('the current picture and the new one stand side by side as images, and only the other items are in the table', async () => {
  const { container } = show();

  await waitFor(() => expect(srcs('mark')).toEqual(['/api/branding/images/mark-1.png', '/api/branding/images/mark-1.png', 'blob:1', 'blob:1']));
  expect(api.readCardPicture).toHaveBeenCalledWith('s-1', 'conf-edit-10', 'mark');
  expect(container.querySelector('iframe, object, embed, svg script')).toBeNull();
  expect([...container.querySelectorAll('.change-table tbody tr')].map((r) => r.firstChild!.textContent)).toEqual(['productName']);
  expect(screen.queryByTestId('confirm-amend')).toBeNull();
});

test('a wanted picture holds the approval until it is chosen, and the approval names it', async () => {
  show();
  expect(run().disabled).toBe(true);

  fireEvent.change(screen.getByTestId('confirm-picture-file-favicon'), { target: { files: [file('tab.svg')] } });

  await waitFor(() => expect(run().disabled).toBe(false));
  expect(srcs('favicon').at(-1)).toMatch(/^blob:/);
  fireEvent.click(run());
  await waitFor(() => expect(onDecide).toHaveBeenCalled());
  expect(onDecide.mock.calls[0].slice(0, 4)).toEqual(['conf-edit-10', 'approve', {}, { favicon: 'tab.svg (1)' }]);
});

test('a dropped or pasted picture takes the place of the given one, and is not left to the composer behind the card', async () => {
  const outside = vi.fn();
  render(<div onDrop={outside} onPaste={outside}><ConfirmationCard sessionId="s-1" confirmation={card} onDecide={onDecide} /></div>);
  const spot = screen.getByTestId('confirm-picture-new-mark');

  fireEvent.drop(spot, { dataTransfer: { files: [file('dropped.svg')] } });
  await waitFor(() => expect(api.putCardPicture).toHaveBeenCalledTimes(1));
  await waitFor(() => expect(spot.getAttribute('aria-busy')).toBe('false'));
  fireEvent.paste(spot, { clipboardData: { files: [file('pasted.svg')] } });
  await waitFor(() => expect(api.putCardPicture).toHaveBeenCalledTimes(2));

  expect(api.putCardPicture.mock.calls.map((c) => (c[3] as File).name)).toEqual(['dropped.svg', 'pasted.svg']);
  expect(outside).not.toHaveBeenCalled();
});

test('a refused picture is told on the card, the one before it stays and another can be chosen', async () => {
  api.putCardPicture.mockRejectedValueOnce(new ApiError(400, 'the image must be PNG', 'confirmation.pictureType'));
  show();
  await waitFor(() => expect(srcs('mark')).toContain('blob:1'));

  fireEvent.change(screen.getByTestId('confirm-picture-file-mark'), { target: { files: [file('notes.svg')] } });

  expect((await screen.findByRole('alert')).textContent).toMatch(/PNG, JPEG, WebP, SVG or ICO/);
  expect(srcs('mark')).toContain('blob:1');
  fireEvent.change(screen.getByTestId('confirm-picture-file-mark'), { target: { files: [file('good.svg')] } });
  await waitFor(() => expect(screen.queryByRole('alert')).toBeNull());
});

test('a cleared logo shows what stands there after the write: the product\'s own, or the picture the card puts in its pair', async () => {
  const cleared = (field: string) => ({ target: field, from: `${field}-1.png`, to: '(none)', picture: { field, now: `${field}-1.png` } });
  const { unmount } = show({ ...card, changes: [cleared('logoLight'), cleared('logoDark')] });
  expect([srcs('logoLight')[1], srcs('logoDark')[1]]).toEqual([FIRST_PICTURES.logoLight, FIRST_PICTURES.logoDark]);

  fireEvent.change(screen.getByTestId('confirm-picture-file-logoDark'), { target: { files: [file('dark.svg')] } });
  await waitFor(() => expect(srcs('logoLight')[1]).toMatch(/^blob:/));
  expect(srcs('logoLight')[1]).toBe(srcs('logoDark')[1]);
  unmount();

  show({ ...card, changes: [cleared('logoLight'), { target: 'logoDark', from: '(none)', to: 'icon.svg', picture: { field: 'logoDark', pick: 'given' } }] });
  await waitFor(() => expect(srcs('logoLight')[1]).toMatch(/^blob:/));
  expect(api.readCardPicture.mock.calls.map((c) => c[2])).toEqual(['logoDark', 'logoDark']);
});
