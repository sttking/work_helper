import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, expect, test } from 'vitest';
import { PeopleInput, type PickedPerson } from './PeopleInput';

// boundary — picking people by name: Enter takes the lit candidate and never submits the form while a name is being typed, a
// person is picked once, and Backspace in the empty box drops the last. Two accounts of one name are told apart by their ids,
// in the list and once picked.

afterEach(cleanup);

const ALL = [{ id: 'kim1', name: '김민지' }, { id: 'kim2', name: '김서준' },
  { id: 'gildong@example.com', name: '홍길동' }, { id: 'gildong@mail.example.org', name: '홍길동' }, { id: 'lone@example.com', name: 'lone@example.com' }];
let submitted = 0;

function Harness() {
  const [value, setValue] = useState<PickedPerson[]>([]);
  return (
    <form onSubmit={(e) => { e.preventDefault(); submitted += 1; }}>
      <PeopleInput id="p" value={value} onChange={setValue} find={async (words) => ALL.filter((p) => p.name.includes(words))} />
      <output>{value.map((p) => p.id).join('|')}</output>
    </form>
  );
}

const box = () => screen.getByRole('combobox');
const type = (value: string) => fireEvent.change(box(), { target: { value } });
const key = (name: string, over = {}) => fireEvent.keyDown(box(), { key: name, ...over });
const picked = () => screen.getByRole('status').textContent;

test('the arrows move among the people found, Enter takes one, and one already picked is not offered again', async () => {
  submitted = 0;
  render(<Harness />);
  type('김');
  // 답이 오기 전의 Enter 는 아무도 고르지 않고 form 도 보내지 않는다.
  expect(key('Enter')).toBe(false);
  expect(await screen.findAllByRole('option')).toHaveLength(2);
  key('Enter', { isComposing: true });
  expect(picked()).toBe('');
  key('ArrowDown');
  key('Enter');
  expect(picked()).toBe('kim2');
  expect(submitted).toBe(0);

  type('김');
  expect((await screen.findAllByRole('option')).map((o) => o.textContent)).toEqual([expect.stringContaining('김민지')]);
  type('');
  key('Backspace');
  expect(picked()).toBe('');
});

test('a name nobody has says so and offers nothing to press', async () => {
  render(<Harness />);
  type('zzz');
  expect(await screen.findByText('Nobody by that name')).toBeTruthy();
  expect(screen.queryAllByRole('option')).toEqual([]);
});

test('two accounts of one name show their addresses in the list, and the one picked alone keeps its address', async () => {
  const { container } = render(<Harness />);
  type('홍길동');
  expect((await screen.findAllByRole('option')).map((o) => o.querySelector('.form__people-who')!.textContent))
    .toEqual(['홍길동 gildong@example.com', '홍길동 gildong@mail.example.org']);
  key('ArrowDown');
  key('Enter');
  expect(picked()).toBe('gildong@mail.example.org');
  const tag = () => container.querySelector('.form__person')!;
  expect(tag().textContent).toContain('gildong@mail.example.org');
  expect(screen.getByRole('button').getAttribute('aria-label')).toContain('gildong@mail.example.org');
  key('Backspace');

  type('김서준');
  expect((await screen.findByRole('option')).textContent).toContain('kim2');
  key('Enter');
  expect(tag().textContent).not.toContain('kim2');
});

test('an account whose name is its address says it once', async () => {
  render(<Harness />);
  type('lone');
  expect((await screen.findByRole('option')).querySelector('.form__people-who')!.textContent!.trim()).toBe('lone@example.com');
});
