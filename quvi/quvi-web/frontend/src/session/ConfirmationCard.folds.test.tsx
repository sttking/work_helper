import { cleanup, fireEvent, render } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { ConfirmationCard } from './ConfirmationCard';
import type { ConfirmationEntry } from './types';

afterEach(cleanup);

const card = (over: Partial<ConfirmationEntry>) => render(<ConfirmationCard sessionId="s" onDecide={async () => false}
  confirmation={{ type: 'confirmation', id: 'c1', tool: 'EditSettings', state: 'waiting', ...over }} />).container;
const more = (root: ParentNode) => root.querySelectorAll<HTMLButtonElement>('.call-lines__more');

// invariant — nothing a press lets through is out of the person's reach on the card: what is folded says so and opens whole.
test('two long values that differ only at the end are folded to where they differ, and open whole', () => {
  const same = 'x'.repeat(400);
  const root = card({ changes: [{ target: 'body', from: `${same} keep the rows`, to: `${same} delete the rows` }] });
  expect(root.textContent).toContain('keep the rows');
  expect(root.textContent).toContain('delete the rows');
  expect(root.textContent).not.toContain(same);
  expect(more(root)).toHaveLength(2);
  fireEvent.click(more(root)[1]);
  expect(root.textContent).toContain(`${same} delete the rows`);
});

test('an address behind a label in a new value is written out', () => {
  const to = '[here](https://quring.example/pay?all=1) https://quring.example/a';
  const root = card({ changes: [{ target: 'body', to }] });
  expect(root.querySelector('td:last-child')!.textContent).toBe(to);
});

test('the lines of a server past the thirtieth are counted and open, and its long line opens with its links', () => {
  const lines = ['Changes the rows', ...Array.from({ length: 39 }, (_, i) => `line ${i}`), `${'y'.repeat(600)} [see](https://quring.example/x) end`];
  const root = card({ summary: lines });
  expect(root.textContent).not.toContain('line 30');
  expect(more(root)[0].textContent).toMatch(/10.*40/);
  fireEvent.click(more(root)[0]);
  expect(root.textContent).toContain('line 30');
  expect(root.querySelector('a')).toBeNull();
  fireEvent.click(more(root)[0]);
  expect(root.querySelector('a')!.textContent).toBe('see');
});

const row = { target: 'scheduleCron', from: '0 0 3 * * *', to: '0 17 2 * * WED,FRI',
  shown: { name: 'Schedule', from: 'Every day at 03:00', to: 'Every Wednesday and Friday at 02:17', rawFrom: '0 0 3 * * *', rawTo: '0 17 2 * * WED,FRI' } };
const kept = { target: 'name', from: 'Sales', to: 'Sales', kept: true, shown: { name: 'Name', from: 'Sales', to: 'Sales' } };
const visible = (root: ParentNode) => {
  const copy = root.cloneNode(true) as HTMLElement;
  copy.querySelectorAll('details:not([open]) > :not(summary)').forEach((el) => el.remove());
  return copy.textContent!;
};

// invariant — the person reads what the press does, then the changes in words; what stays and what is stored are folded, not gone.
// Rule: UX-I28
test('the card says what it does first, then item, now and after in words, with what stays and what is stored folded', () => {
  const root = card({ tool: 'EditPipelines', summary: ['Changes the Pipeline "Sales".', 'It runs next on Wednesday.'], changes: [row, kept], source: 'data (data.example)' });
  const text = visible(root);
  expect(root.querySelector('.cv-confirm-lead')!.textContent).toBe('Changes the Pipeline "Sales".');
  expect(text.indexOf('Changes the Pipeline')).toBeLessThan(text.indexOf('Schedule'));
  expect([...root.querySelectorAll('table')[0].querySelectorAll('td')].map((td) => td.textContent)).toEqual(['Schedule', 'Every day at 03:00', 'Every Wednesday and Friday at 02:17']);
  expect(text).toContain('data (data.example)');
  for (const folded of ['scheduleCron', '0 17 2 * * WED,FRI', 'EditPipelines']) {
    expect(text).not.toContain(folded);
    expect(root.textContent).toContain(folded);
  }
  expect(text).toContain('Stays as it is: 1');
  expect(text).not.toContain('Name');
  expect(root.textContent).toContain('NameSales');
});

test('a warning and what goes with the write are never folded, and a card from before there were words still shows its values', () => {
  const root = card({ summary: ['Deletes the column.'], warning: 'It cannot be undone.', sections: [{ name: 'Deleted with it', items: ['Sum of sales', 'Join to stores'] },
    { name: 'SQL', text: 'SELECT 1\nFROM t' }], changes: [{ target: 'level', from: 'info', to: 'warning' }] });
  const text = visible(root);
  for (const said of ['It cannot be undone.', 'Deleted with it', 'Sum of sales', 'Join to stores', 'SELECT 1\nFROM t', 'level', 'info', 'warning']) expect(text).toContain(said);
});
