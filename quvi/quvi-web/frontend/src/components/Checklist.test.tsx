import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, expect, test } from 'vitest';
import { Checklist } from './Checklist';

afterEach(cleanup);

const GROUPS = [{ name: 'Data', items: [
  { value: 'ask', label: 'AskData', description: 'Hands a question to the data agent' },
  { value: 'sql', label: 'sql.execute', description: 'Runs a SELECT' },
  { value: 'locked', label: 'Locked', description: 'Not for this role', disabled: true },
] }];

function Harness() {
  const [value, setValue] = useState<string[]>([]);
  return <><Checklist aria-label="Tools" groups={GROUPS} value={value} onChange={setValue} /><output>{value.join('|')}</output></>;
}

// Locks: a group's select-all never picks a row the person cannot see or cannot pick — either would save a value nobody chose.
test('select-all while filtering picks only the rows shown, and never a disabled row', () => {
  render(<Harness />);
  fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'select' } });
  const all = screen.getAllByRole('checkbox')[0];
  fireEvent.click(all);
  expect(screen.getByRole('status').textContent).toBe('sql');

  fireEvent.change(screen.getByRole('searchbox'), { target: { value: '' } });
  fireEvent.click(screen.getAllByRole('checkbox')[0]);
  expect(screen.getByRole('status').textContent?.split('|').sort()).toEqual(['ask', 'sql']);
});
