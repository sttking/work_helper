import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { createRef, useState } from 'react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { QuestionInput } from './QuestionInput';
import { PASTE_CHARS, PASTE_LINES, shouldFoldPaste } from './long-paste';

beforeEach(() => {
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function Harness({ onSend }: { onSend: (text?: string) => void }) {
  const [text, setText] = useState('');
  return (
    <QuestionInput
      text={text}
      setText={setText}
      onSend={onSend}
      empty
      members={[]}
      running={false}
      stopping={false}
      onStop={() => undefined}
      canAttach
      images
      attached={[]}
      uploading={[]}
      onAttach={() => undefined}
      onDetach={() => undefined}
      inputRef={createRef()}
      submitRef={createRef()}
    />
  );
}

const pasteText = (input: HTMLElement, plain: string) => {
  const event = new Event('paste', { bubbles: true, cancelable: true });
  Object.defineProperty(event, 'clipboardData', {
    value: {
      items: [{ kind: 'string', type: 'text/plain' }],
      getData: (type: string) => (type === 'text/plain' ? plain : ''),
    },
  });
  act(() => { input.dispatchEvent(event); });
  return event;
};

test('short text is not folded; >800 chars or >10 lines is folded', () => {
  expect(shouldFoldPaste('a'.repeat(PASTE_CHARS))).toBe(false);
  expect(shouldFoldPaste('a'.repeat(PASTE_CHARS + 1))).toBe(true);
  expect(shouldFoldPaste(Array(PASTE_LINES).fill('line').join('\n'))).toBe(false);
  expect(shouldFoldPaste(Array(PASTE_LINES + 1).fill('line').join('\n'))).toBe(true);
});

test('long paste folds into a token chip and expands back to full text on submit', () => {
  const onSend = vi.fn();
  render(<Harness onSend={onSend} />);
  const input = screen.getByLabelText('Message') as HTMLTextAreaElement;
  const longText = Array(12).fill('log line').join('\n');

  const event = pasteText(input, longText);
  expect(event.defaultPrevented).toBe(true);
  expect(input.value).toMatch(/^\[.+\]$/);
  expect(screen.getByTestId('paste-chips').textContent).toContain(input.value.slice(1, -1));

  fireEvent.keyDown(input, { key: 'Enter' });
  expect(onSend).toHaveBeenCalledWith(longText);
});

test('clicking a paste chip expands the original text in place', () => {
  const onSend = vi.fn();
  render(<Harness onSend={onSend} />);
  const input = screen.getByLabelText('Message') as HTMLTextAreaElement;
  const longText = 'x'.repeat(PASTE_CHARS + 10);

  pasteText(input, longText);
  const chip = screen.getByTestId('paste-chips').querySelector('button')!;
  fireEvent.click(chip);

  expect(input.value).toBe(longText);
  expect(screen.queryByTestId('paste-chips')).toBeNull();
});
