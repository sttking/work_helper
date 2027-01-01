import { cleanup, fireEvent, render } from '@testing-library/react';
import { useRef, useState } from 'react';
import { afterEach, expect, test, vi } from 'vitest';
import { COMPOSER_RESIZED } from './composerMotion';
import { QuestionInput } from './QuestionInput';

// incident (2026-12-30): with nine lines or more written, each key moved the conversation above. The box gave way for the moment its
// words were measured, and the conversation lost where it was scrolled to.
// invariant — the box keeps its height while the input is measured, and what is moved for the eye leaves nothing behind.

const LINE = 22;

function Box() {
  const [text, setText] = useState('');
  const input = useRef<HTMLTextAreaElement>(null);
  const submit = useRef<HTMLButtonElement>(null);
  return <QuestionInput text={text} setText={setText} onSend={() => undefined} empty={false} members={[]} running={false} stopping={false}
    onStop={() => undefined} canAttach={false} onAttach={() => undefined} attached={[]} uploading={[]} onDetach={() => undefined}
    inputRef={input} submitRef={submit} {...({} as object)} />;
}

afterEach(() => { cleanup(); vi.restoreAllMocks(); delete (Element.prototype as { animate?: unknown }).animate; vi.unstubAllGlobals(); });

test('the box holds its height while the input is measured, and lets go of it after', () => {
  const held: string[] = [];
  vi.spyOn(HTMLElement.prototype, 'offsetHeight', 'get').mockReturnValue(200);
  vi.spyOn(HTMLElement.prototype, 'scrollHeight', 'get').mockImplementation(function (this: HTMLElement) {
    if (this.id === 'questionInput') held.push(this.closest<HTMLElement>('.question-form')!.style.height);
    return 12 + LINE * (this as HTMLTextAreaElement).value?.split('\n').length;
  });
  const { getByTestId, container } = render(<Box />);
  const input = container.querySelector('textarea')!;
  fireEvent.change(input, { target: { value: Array.from({ length: 10 }, (_, i) => i).join('\n') } });
  fireEvent.change(input, { target: { value: Array.from({ length: 11 }, (_, i) => i).join('\n') } });
  expect(held.length).toBeGreaterThan(0);
  expect(new Set(held)).toEqual(new Set(['200px']));
  expect(getByTestId('question-form').style.height).toBe('');
  expect(input.style.height).toBe('192px');
});

test('it moves on a new line, once, and the caret is given back when the next line cuts the motion short', () => {
  const made: { cancel: ReturnType<typeof vi.fn>; onfinish: (() => void) | null }[] = [];
  vi.stubGlobal('matchMedia', () => ({ matches: false, addEventListener: () => undefined, removeEventListener: () => undefined }));
  Element.prototype.animate = vi.fn(() => { const a = { cancel: vi.fn(), onfinish: null }; made.push(a); return a as unknown as Animation; });
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue({ measureText: () => ({ width: 40 }) } as never);
  vi.spyOn(HTMLElement.prototype, 'scrollHeight', 'get').mockImplementation(function (this: HTMLElement) {
    return 12 + LINE * ((this as HTMLTextAreaElement).value?.split('\n').length ?? 1);
  });
  const { container } = render(<Box />);
  const input = container.querySelector('textarea')!;
  // jsdom does not keep the caret at the end of what is written.
  Object.defineProperty(input, 'selectionStart', { get: () => input.value.length, set: () => undefined });
  const write = (value: string) => fireEvent.change(input, { target: { value } });
  const ghosts = () => container.querySelectorAll('.question-caret').length;
  // No stylesheet here: the height of one line is said by hand.
  input.style.minHeight = '34px';
  input.style.minHeight = '34px';
  input.focus();
  write('a');
  made.length = 0;
  write('a\n');
  // The box, the words and the caret that stays behind.
  expect(made).toHaveLength(3);
  expect([ghosts(), input.style.caretColor]).toEqual([1, 'transparent']);
  write('a\nb');
  expect(made).toHaveLength(3);
  write('a\nb\n');
  expect(made).toHaveLength(5);
  expect(made[0].cancel).toHaveBeenCalled();
  expect([ghosts(), input.style.caretColor]).toEqual([0, '']);
});

// incident (2026-12-30): after a long message was sent, the conversation took longer than 0.6 s to reach it. The box shrank in a motion of
// its own meanwhile.
test('emptied, as when it is sent, it stands at one line at once, and a motion under way ends', () => {
  const made: { cancel: ReturnType<typeof vi.fn>; onfinish: (() => void) | null }[] = [];
  vi.stubGlobal('matchMedia', () => ({ matches: false, addEventListener: () => undefined, removeEventListener: () => undefined }));
  Element.prototype.animate = vi.fn(() => { const a = { cancel: vi.fn(), onfinish: null }; made.push(a); return a as unknown as Animation; });
  vi.spyOn(HTMLElement.prototype, 'scrollHeight', 'get').mockImplementation(function (this: HTMLElement) {
    return 12 + LINE * ((this as HTMLTextAreaElement).value?.split('\n').length ?? 1);
  });
  const { getByTestId, container } = render(<Box />);
  const input = container.querySelector('textarea')!;
  const box = getByTestId('question-form');
  const told: boolean[] = [];
  box.addEventListener(COMPOSER_RESIZED, (e) => told.push((e as CustomEvent<{ smooth: boolean }>).detail.smooth));
  input.style.minHeight = '34px';
  fireEvent.change(input, { target: { value: 'a\nb\nc' } });
  expect(box.classList.contains('is-multiline')).toBe(true);
  const grown = made.length;
  expect(grown).toBeGreaterThan(0);
  fireEvent.change(input, { target: { value: '' } });
  expect(made).toHaveLength(grown);
  expect(made[0].cancel).toHaveBeenCalled();
  expect([box.classList.contains('is-multiline'), input.style.height]).toEqual([false, '34px']);
  // The conversation is told, and does not set out on a motion of its own either.
  expect(told).toEqual([true, false]);
});
