import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, expect, test } from 'vitest';
import { Tabs, tabPanelProps } from './Tabs';

afterEach(cleanup);

function Harness() {
  const [tab, setTab] = useState<'a' | 'b' | 'c'>('a');
  return (
    <>
      <Tabs aria-label="Parts" idPrefix="p" value={tab} onChange={setTab}
        tabs={[{ id: 'a', label: 'Tables' }, { id: 'b', label: 'Metrics' }, { id: 'c', label: 'Joins' }]} />
      <div {...tabPanelProps('p', tab)}>{tab}</div>
    </>
  );
}

const tab = (name: string) => screen.getByRole('tab', { name });

// Locks: the strip is one Tab stop and the arrows, Home and End move focus and open the tab they land on.
test('only the open tab is in Tab order, and arrows, Home and End move and open with wrap-around', () => {
  render(<Harness />);
  expect([tab('Tables').tabIndex, tab('Metrics').tabIndex, tab('Joins').tabIndex]).toEqual([0, -1, -1]);

  tab('Tables').focus();
  fireEvent.keyDown(tab('Tables'), { key: 'ArrowLeft' });
  expect(document.activeElement).toBe(tab('Joins'));
  expect(tab('Joins').getAttribute('aria-selected')).toBe('true');
  expect(tab('Joins').tabIndex).toBe(0);

  fireEvent.keyDown(tab('Joins'), { key: 'Home' });
  expect(tab('Tables').getAttribute('aria-selected')).toBe('true');
  fireEvent.keyDown(tab('Tables'), { key: 'End' });
  expect(tab('Joins').getAttribute('aria-selected')).toBe('true');
  fireEvent.keyDown(tab('Joins'), { key: 'ArrowRight' });
  expect(document.activeElement).toBe(tab('Tables'));
});

test('with an id prefix each tab names its panel and the panel names its tab', () => {
  render(<Harness />);
  const panel = screen.getByRole('tabpanel');
  expect(tab('Tables').getAttribute('aria-controls')).toBe(panel.id);
  expect(panel.getAttribute('aria-labelledby')).toBe(tab('Tables').id);
});

// invariant — a browser translator leaves the tab names alone and still reaches the actions beside them.
// Rule: UX-I17
test('the strip is closed to a browser translator and the actions beside it are not', () => {
  render(<Tabs value="a" onChange={() => {}} tabs={[{ id: 'a', label: 'Tables' }]} actions={<button type="button">Add</button>} />);
  expect(tab('Tables').closest('[translate="no"]')).toBe(screen.getByRole('tablist'));
  expect(screen.getByRole('button', { name: 'Add' }).closest('[translate="no"]')).toBeNull();
});
