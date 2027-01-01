// Purpose: invariant — a quote stands apart from what the person writes and is sent ahead of it, unchanged; a `>` typed by hand stays in the box.
import { useRef } from 'react';
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { DraftQuestionInput } from './DraftQuestionInput';
import { draftOf, writeDraft } from './drafts';
import { withQuote } from './quote';

const onSend = vi.fn();
const onEditWaiting = vi.fn();
function Composer() {
  return <DraftQuestionInput draftKey="c" onSend={onSend} empty={false} members={[]} running={false} stopping={false} onStop={() => undefined}
    canAttach={false} attached={[]} uploading={[]} onAttach={() => undefined} onDetach={() => undefined} onEditWaiting={onEditWaiting}
    inputRef={useRef(null)} submitRef={useRef(null)} />;
}
const box = () => document.getElementById('questionInput') as HTMLTextAreaElement;
const type = (value: string) => fireEvent.change(box(), { target: { value } });
const quote = (words: string) => act(() => writeDraft('c', withQuote(draftOf('c'), words)));

beforeEach(() => vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} }));
afterEach(() => {
  cleanup();
  writeDraft('c', '');
  vi.clearAllMocks();
  vi.unstubAllGlobals();
});

test('the quote goes ahead of the words, and the box holds the words alone', () => {
  render(<Composer />);
  type('By how much?');
  quote('one\n\ntwo');
  expect(box().value).toBe('By how much?');
  expect(screen.getByTestId('composer-quote').textContent).toContain('one\ntwo');
  type('By how much now?');
  fireEvent.keyDown(box(), { key: 'Enter' });
  expect(onSend).toHaveBeenCalledWith('> one\n> two\n\nBy how much now?');
});

test('removed, it leaves the words; left and come back to, it stands again', () => {
  const first = render(<Composer />);
  quote('one');
  type('mine');
  first.unmount();
  render(<Composer />);
  expect(box().value).toBe('mine');
  fireEvent.click(screen.getByTestId('composer-quote-remove'));
  expect(screen.queryByTestId('composer-quote')).toBeNull();
  expect([box().value, draftOf('c')]).toEqual(['mine', 'mine']);
});

test('a quote typed by hand is not taken out of the box while it is typed', () => {
  render(<Composer />);
  for (const text of ['>', '> a', '> a\n\n', '> a\n\nb']) {
    type(text);
    expect(box().value).toBe(text);
  }
  expect(screen.queryByTestId('composer-quote')).toBeNull();
});

test('↑ does not bring a waiting message back in front of a quote', () => {
  render(<Composer />);
  quote('one');
  fireEvent.keyDown(box(), { key: 'ArrowUp' });
  expect(onEditWaiting).not.toHaveBeenCalled();
});
