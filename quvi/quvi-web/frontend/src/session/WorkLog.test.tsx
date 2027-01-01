// invariant — in the work log, calls of one tool in a row stand under its name once with how many there were, and each keeps its
// own line: what it was called with, and what went wrong with it.
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import type { Row } from './reducer';
import { ToolCard } from './ToolCard';
import type { ToolCallEntry, ToolStep } from './types';
import { WorkLog } from './WorkLog';

afterEach(cleanup);

const call = (id: string, name: string, more: Partial<ToolCallEntry> = {}): Row =>
  ({ key: id, workflowId: 'w1', entry: { type: 'toolCall', id, name, state: 'ok', input: `{"id":"${id}"}`, ...more } }) as Row;
const said = (id: string): Row => ({ key: id, workflowId: 'w1', entry: { type: 'agentMessage', id, text: 'half way', at: 1 } }) as unknown as Row;

const log = (entries: Row[], live = false, steps?: ToolStep[]) => (
  <WorkLog entries={entries} workflowId="w1" live={live} onClose={() => undefined} renderTool={(row) => (
    <ToolCard tool={row.entry as ToolCallEntry} live={live} signal={undefined} steps={row.key === 'a' ? steps : undefined} now={0} stopping={false} />
  )} />
);
const head = (group: HTMLElement) => group.firstElementChild as HTMLElement;

test('calls of one tool in a row stand under one name with their number, each with its own arguments', () => {
  render(log([call('a', 'LoadTools'), call('b', 'ListOrders'), call('c', 'ListOrders'), call('d', 'ListOrders'), call('e', 'ReadOrder')]));

  const group = screen.getByTestId('call-group');
  expect(head(group).textContent).toBe('ListOrders3 times');
  expect(head(group).querySelector('.tool-call--ok, [aria-label="Done"]')).not.toBeNull();
  expect(within(group).getAllByRole('listitem').map((li) => li.querySelector('.tool-call-arg')?.textContent)).toEqual(['id=b', 'id=c', 'id=d']);
  expect(group.contains(screen.getByTestId('tool-a'))).toBe(false);
  expect(group.contains(screen.getByTestId('tool-e'))).toBe(false);
});

test('words between two calls, another server or a subagent keep them apart', () => {
  render(log([call('a', 'X'), said('m'), call('b', 'X'), call('c', 'X', { server: 's2' }), call('d', 'X', { server: 's2', parentId: 'task1' })]));
  expect(screen.queryByTestId('call-group')).toBeNull();
});

test('a failed call in a group says so on its own line, and the head counts it', () => {
  render(log([call('a', 'X'), call('b', 'X', { state: 'fail' }), call('c', 'X')]));
  const group = screen.getByTestId('call-group');
  expect(head(group).textContent).toBe('X3 times · 1 failed');
  expect(head(group).classList.contains('tool-call--fail')).toBe(true);
  expect(within(screen.getByTestId('tool-b')).getByTestId('tool-fail')).toBeTruthy();
  expect(within(screen.getByTestId('tool-a')).queryByTestId('tool-fail')).toBeNull();
});

test('a group runs only while its turn does', () => {
  const rows = [call('a', 'X'), call('b', 'X', { state: 'run' })];
  const { rerender } = render(log(rows, true));
  expect(head(screen.getByTestId('call-group')).classList.contains('tool-call--running')).toBe(true);
  rerender(log(rows, false));
  expect(head(screen.getByTestId('call-group')).classList.contains('tool-call--ended')).toBe(true);
});

test('steps a person opened stay open when the next call makes a group of it', () => {
  const steps = [{ step: 'Query', status: 'completed' }] as ToolStep[];
  const { rerender } = render(log([call('a', 'AskData')], false, steps));
  fireEvent.click(screen.getByTestId('tool-toggle'));
  expect(screen.getByTestId('tool-steps')).toBeTruthy();
  rerender(log([call('a', 'AskData'), call('b', 'AskData')], false, steps));
  expect(screen.getByTestId('call-group')).toBeTruthy();
  expect(screen.getByTestId('tool-steps')).toBeTruthy();
});
