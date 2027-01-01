import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, expect, test } from 'vitest';
import { TagsInput } from './TagsInput';

afterEach(cleanup);

function Harness({ initial = [] as string[] }) {
  const [value, setValue] = useState(initial);
  return (
    <form onSubmit={(e) => { e.preventDefault(); document.body.dataset.submitted = '1'; }}>
      <TagsInput id="t" value={value} onChange={setValue} />
      <output>{value.join('|')}</output>
    </form>
  );
}

const box = () => document.getElementById('t') as HTMLInputElement;
const tags = () => screen.getByRole('status').textContent;

// Locks: typed values become chips on Enter or comma, a repeat in other case is dropped, and an IME Enter only settles the syllable.
test('Enter and comma add a chip, a case-insensitive repeat is dropped, and Enter while composing adds nothing', () => {
  render(<Harness initial={['user1@example.com']} />);
  fireEvent.change(box(), { target: { value: 'user2@example.com' } });
  fireEvent.keyDown(box(), { key: 'Enter' });
  fireEvent.change(box(), { target: { value: 'USER1@example.com' } });
  fireEvent.keyDown(box(), { key: ',' });
  expect(tags()).toBe('user1@example.com|user2@example.com');
  expect(box().value).toBe('');

  fireEvent.change(box(), { target: { value: '한' } });
  fireEvent.keyDown(box(), { key: 'Enter', isComposing: true });
  expect(tags()).toBe('user1@example.com|user2@example.com');
  expect(box().value).toBe('한');
});

test('× removes its chip and Backspace in an empty box removes the last one', () => {
  render(<Harness initial={['a@example.com', 'b@example.com', 'c@example.com']} />);
  fireEvent.click(screen.getByRole('button', { name: 'Remove a@example.com' }));
  expect(tags()).toBe('b@example.com|c@example.com');
  fireEvent.keyDown(box(), { key: 'Backspace' });
  expect(tags()).toBe('b@example.com');
});
