import { cleanup, createEvent, fireEvent, render, screen } from '@testing-library/react';
import { act } from 'react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { t } from '../i18n';
import { offerVoice, START_VOICE } from '../voice/asked';
import { ConfirmationCard } from './ConfirmationCard';
import type { ConfirmationEntry } from './types';

// invariant — only a person's own press approves the card that opens the microphone: a click made by a script approves nothing, and where
// no voice stands the card cannot be approved at all.
// Rule: QAP-C34

const { press } = vi.hoisted(() => ({ press: { real: true } }));
vi.mock('../voice/asked', async (original) => ({ ...(await original<typeof import('../voice/asked')>()), isPress: (e: Event) => press.real || e.isTrusted }));

const card = (tool: string) => ({ type: 'confirmation', id: 'c1', tool, summary: ['Turns the voice on'], state: 'waiting' }) as ConfirmationEntry;
const decide = vi.fn(async () => [] as never[]);
const stand = (tool = START_VOICE) => render(<ConfirmationCard sessionId="chat" confirmation={card(tool)} onDecide={decide} />);
const run = () => screen.getByTestId('confirm-run') as HTMLButtonElement;
let gone = () => {};

beforeEach(() => { decide.mockClear(); press.real = true; gone = offerVoice({ stands: () => ({ voice: 'off', recording: false }), hinders: async () => null, start: async () => null }); });
afterEach(() => { cleanup(); gone(); });

it('is approved by a press, and says what the press does', async () => {
  stand();
  expect(run().textContent).toBe(t('confirm.voice.run'));
  await act(async () => { fireEvent.click(run()); });
  expect(decide).toHaveBeenCalledOnce();
});

it('is not approved by a click a script made, nor by a key it sent', async () => {
  press.real = false;
  stand();
  await act(async () => {
    run().click();
    fireEvent(run(), createEvent.click(run()));
    fireEvent.keyDown(run(), { key: 'Enter' });
  });
  expect(decide).not.toHaveBeenCalled();
});

it('leaves every other card as it was', async () => {
  press.real = false;
  stand('SendMail');
  expect(run().textContent).toBe(t('confirm.run'));
  await act(async () => { run().click(); });
  expect(decide).toHaveBeenCalledOnce();
});

it('cannot be approved where no voice stands, and can once it does', () => {
  gone();
  stand();
  expect(run().disabled).toBe(true);
  expect(screen.getByText(t('confirm.voice.none'))).toBeTruthy();
  act(() => { gone = offerVoice({ stands: () => ({ voice: 'off', recording: false }), hinders: async () => null, start: async () => null }); });
  expect(run().disabled).toBe(false);
});
