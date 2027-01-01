import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { AskQuestion, type AskQuestionItem } from './AskQuestion';

afterEach(cleanup);

const REGION: AskQuestionItem = { header: 'Region', question: 'Which region?', options: [{ label: 'East' }, { label: 'West' }] };
const METRICS: AskQuestionItem = { header: 'Metric', question: 'Which metrics?', multiSelect: true, options: [{ label: 'Sales' }, { label: 'Cost' }] };

const sendButton = () => screen.getByRole('button', { name: 'Send answer', hidden: true }) as HTMLButtonElement;

// Locks: one single-pick question sends on the pick itself; several questions send one `header: answer` line each, only once all are answered.
test('a lone single-pick question sends on pick; several send header-prefixed lines once complete', () => {
  const lone = vi.fn();
  const { unmount } = render(<AskQuestion questions={[REGION]} onAnswer={lone} />);
  fireEvent.click(screen.getByLabelText('West'));
  expect(lone).toHaveBeenCalledWith('West', [{ labels: ['West'], other: '' }]);
  unmount();

  const both = vi.fn();
  render(<AskQuestion questions={[REGION, METRICS]} onAnswer={both} />);
  fireEvent.click(screen.getByLabelText('East'));
  expect(both).not.toHaveBeenCalled();
  expect(sendButton().disabled).toBe(true);

  fireEvent.click(screen.getByLabelText('Sales'));
  fireEvent.change(screen.getAllByLabelText('Type your own answer')[1], { target: { value: 'Margin' } });
  fireEvent.click(sendButton());
  expect(both).toHaveBeenCalledWith('Region: East\nMetric: Sales, Margin', expect.anything());
});

// Locks: a screen that cannot take the answer (onAnswer returns false) gets the card back open; otherwise it stays locked.
test('onAnswer returning false reopens the card; any other return locks it', () => {
  const refuse = vi.fn(() => false);
  const { container, unmount } = render(<AskQuestion questions={[REGION]} onAnswer={refuse} />);
  fireEvent.click(screen.getByLabelText('East'));
  expect(refuse).toHaveBeenCalledTimes(1);
  expect(container.querySelector('.ask-question')!.getAttribute('data-state')).toBe('open');
  unmount();

  const { container: taken } = render(<AskQuestion questions={[REGION]} onAnswer={() => undefined} />);
  fireEvent.click(screen.getByLabelText('East'));
  expect(taken.querySelector('.ask-question')!.getAttribute('data-state')).toBe('locked');
  expect((screen.getByLabelText('West') as HTMLInputElement).disabled).toBe(true);
});

// Locks: Enter in the free-text field sends, but not the Enter that ends a Korean IME syllable.
test('Enter sends the typed answer, except while an IME is composing', () => {
  const onAnswer = vi.fn();
  render(<AskQuestion questions={[{ header: 'Name', question: 'What should it be called?' }]} onAnswer={onAnswer} />);
  const field = screen.getByLabelText('Type your answer');
  fireEvent.change(field, { target: { value: 'Sales by month' } });

  fireEvent.keyDown(field, { key: 'Enter', keyCode: 229 });
  expect(onAnswer).not.toHaveBeenCalled();

  fireEvent.keyDown(field, { key: 'Enter', keyCode: 13 });
  expect(onAnswer).toHaveBeenCalledWith('Sales by month', [{ labels: [], other: 'Sales by month' }]);
});

// Locks: a draft an option carries can be read before the pick, exactly as written and never as HTML, and reading it (a press on it)
// sends nothing. An option without one draws no box.
test('an option\'s preview stands open as plain text, and a press on it picks nothing', () => {
  const onAnswer = vi.fn();
  const draft = 'Subject: Hello\n\n  - first\n<img src=x onerror=alert(1)>';
  const { container } = render(<AskQuestion onAnswer={onAnswer}
    questions={[{ header: 'Send', question: 'Send it?', options: [{ label: 'Send', preview: draft }, { label: 'Stop' }] }]} />);
  const previews = container.querySelectorAll('.ask-question__preview');
  expect(previews).toHaveLength(1);
  expect(previews[0].textContent).toBe(draft);
  expect(container.querySelector('img')).toBeNull();

  fireEvent.click(previews[0]);
  expect(onAnswer).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('radio', { name: 'Send' }));
  expect(onAnswer).toHaveBeenCalledWith('Send', [{ labels: ['Send'], other: '' }]);
});

// Locks: a lone question that came without a header shows no empty chip.
test('a question without a header draws no header chip', () => {
  const { container } = render(<AskQuestion questions={[{ ...REGION, header: '' }]} onAnswer={vi.fn()} />);
  expect(container.querySelector('.ask-question__header')).toBeNull();
});
