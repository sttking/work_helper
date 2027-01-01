// incident — 2026-12: at 360px the composer gave the agent chip and the model chip 38px each, so a phone showed two blank pills.
// invariant — a phone has one button for what answers, which names the model (the agent while no model is named, the
// Effort Preset when neither can be picked) and opens every choice as one sheet; a wide screen keeps a chip for each choice.
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { AnswerPicker } from './AnswerPicker';

const width = (phone: boolean) => vi.stubGlobal('matchMedia', (query: string) => ({
  matches: phone && query.includes('767px'), addEventListener() {}, removeEventListener() {},
}));
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const picked = vi.fn();
const props = (over: { model?: string | null; disabled?: boolean; one?: boolean } = {}) => ({
  disabled: over.disabled,
  orchestrator: { available: over.one ? ['claude' as const] : ['native' as const, 'claude' as const], value: 'claude' as const, onChoose: picked },
  model: {
    effort: 'high' as const, accountDefault: null, orchestrator: 'claude' as const, model: over.model ?? null,
    sandbox: { profiles: [{ name: 'node' }] }, onChoose: picked,
  },
});
const chip = () => screen.getByTestId('answer-chip') as HTMLButtonElement;
const headings = () => [...screen.getByTestId('answer-sheet').querySelectorAll('.ctx-menu-heading')].map((h) => h.textContent);

test('a phone names the agent, or the model once there is one, on one button', () => {
  width(true);
  const { rerender } = render(<AnswerPicker {...props()} />);
  expect(chip().textContent).toBe('Claude Code · High');
  expect(screen.queryByTestId('model-chip')).toBeNull();
  expect(screen.queryByTestId('orchestrator-chip')).toBeNull();
  rerender(<AnswerPicker {...props({ model: 'some-model' })} />);
  expect(chip().textContent).toBe('some-model · High');
});

test('the button opens every choice, and a pick is made once and closes the sheet', () => {
  width(true);
  picked.mockClear();
  render(<AnswerPicker {...props()} />);
  fireEvent.click(chip());
  expect(headings()).toEqual(['Runs on', 'Effort Preset', 'Sandbox']);
  fireEvent.click(screen.getByTestId('orchestrator-item-native'));
  expect(picked.mock.calls).toEqual([['native']]);
  expect(screen.queryByTestId('answer-sheet')).toBeNull();
});

test('with one agent there is no agent to choose', () => {
  width(true);
  render(<AnswerPicker {...props({ one: true })} />);
  fireEvent.click(chip());
  expect(headings()).toEqual(['Effort Preset', 'Sandbox']);
});

test('with no model or agent to pick the button says the Effort Preset, and the sheet ends with the model that answers', () => {
  width(true);
  render(<AnswerPicker model={{ effort: null, accountDefault: null, offered: { models: [{ id: 'big', name: 'Big' }], defaultModelId: 'big' } as never, onChoose: picked }} />);
  expect(chip().textContent).toBe('Effort Default');
  fireEvent.click(chip());
  expect(headings()).toEqual(['Effort Preset']);
  expect(screen.getByTestId('model-fixed').textContent).toBe('Answering model Big');
});

test('a turn that starts closes the sheet, and its end does not bring it back', () => {
  width(true);
  const { rerender } = render(<AnswerPicker {...props()} />);
  fireEvent.click(chip());
  rerender(<AnswerPicker {...props({ disabled: true })} />);
  expect(chip().disabled).toBe(true);
  expect(screen.queryByTestId('answer-sheet')).toBeNull();
  rerender(<AnswerPicker {...props()} />);
  expect(screen.queryByTestId('answer-sheet')).toBeNull();
});

test('a new conversation says its Universe on the button and picks it in the sheet', () => {
  width(true);
  const universe = { universes: [1, 2], value: 2, onChoose: picked };
  render(<AnswerPicker {...props()} universe={universe} />);
  expect(chip().querySelector('.question-model-btn__where')?.textContent).toBeTruthy();
  fireEvent.click(chip());
  expect(headings()[0]).toBe('Universe');
});

test('a wide screen keeps a chip for each choice', () => {
  width(false);
  render(<AnswerPicker {...props()} />);
  expect(screen.getByTestId('model-chip')).toBeTruthy();
  expect(screen.getByTestId('orchestrator-chip')).toBeTruthy();
  expect(screen.queryByTestId('answer-chip')).toBeNull();
});
