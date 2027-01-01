// invariant - what a person picked and has not sent counts as theirs, not only what they typed: leaving the screen would lose it.
// Rule: QAP-C27
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { AskQuestion } from '../components/AskQuestion';
import { NewRoom } from '../messages/NewRoom';
import { NoticeForm } from '../messages/NoticeForm';
import { ConfirmationCard } from '../session/ConfirmationCard';
import type { ConfirmationEntry } from '../session/types';
import { lostOnLeaving } from './unsent';

beforeEach(() => {
  vi.stubGlobal('fetch', vi.fn(async (url: string) => Response.json(url.includes('/people') ? { people: [{ id: 'bob', name: 'Bob' }] } : {})));
});
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

it('an option of a question that is not sent yet, and none once it is', () => {
  const { container } = render(<AskQuestion onAnswer={() => undefined} questions={[{ header: 'Days', question: 'Which?', multiSelect: true, options: [{ label: 'Mon' }, { label: 'Tue' }] }]} />);
  expect(lostOnLeaving()).toBe(false);
  fireEvent.click(container.querySelector('input[type="checkbox"]')!);
  expect(lostOnLeaving()).toBe(true);
  fireEvent.click(screen.getByRole('button'));
  expect(lostOnLeaving()).toBe(false);
});

it('a value changed on a confirmation', () => {
  const form = { properties: { days: { type: 'string', title: 'Days', enum: ['7', '30'], default: '7' }, on: { type: 'boolean', title: 'On' } }, required: [] };
  const { container } = render(<ConfirmationCard sessionId="s1" onDecide={async () => []}
    confirmation={{ type: 'confirmation', id: 'c1', tool: 'Edit', summary: ['Change it'], state: 'waiting', form } as unknown as ConfirmationEntry} />);
  expect(lostOnLeaving()).toBe(false);
  fireEvent.click(container.querySelector('input[type="checkbox"]')!);
  expect(lostOnLeaving()).toBe(true);
});

it('the people of a room that is not made yet', async () => {
  render(<NewRoom />);
  expect(lostOnLeaving()).toBe(false);
  fireEvent.change(document.getElementById('roomPeople')!, { target: { value: 'Bo' } });
  const found = await screen.findByRole('option');
  fireEvent.mouseDown(found);
  fireEvent.click(found);
  expect(lostOnLeaving()).toBe(true);
});

it('the group of a notice room that is not saved yet, and not the one it has', () => {
  render(<NoticeForm groups={[{ id: 'g1', name: 'One' }, { id: 'g2', name: 'Two' }]} onDone={() => undefined} onCancel={() => undefined}
    room={{ id: 'n1', title: 'News', groupId: 'g1', writers: [] } as unknown as Parameters<typeof NoticeForm>[0]['room']} />);
  expect(lostOnLeaving()).toBe(false);
  fireEvent.change(document.getElementById('noticeGroup')!, { target: { value: 'g2' } });
  expect(lostOnLeaving()).toBe(true);
});
