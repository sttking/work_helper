// invariant — a model that takes the talk over knows what was said before it, each thing once and in order, and no more than fits.
// Rule: QAP-C21
import { expect, it, vi } from 'vitest';
import { Said } from './said';

const lines = (said: Said): { by: string; text: string; handedOn?: string }[] => JSON.parse(/\[.*\]$/.exec(said.toString())?.[0] ?? '[]');

it('writes down each thing once, as the captions grow, and in the order it was said', () => {
  const said = new Said();
  expect(said.toString()).toBe('');
  said.hear({ person: '', model: 'I am' });
  said.hear({ person: '', model: 'I am listening' });
  said.hear({ person: 'Sales of', model: '' });
  said.hear({ person: 'Sales of May?', model: '' });
  said.hear({ person: 'Sales of May?', model: 'Fifty.' });
  // Another thing it says without a word between.
  said.hear({ person: 'Sales of May?', model: 'Shall I go on?' });
  expect(lines(said)).toEqual([
    { by: 'you', text: 'I am listening' }, { by: 'person', text: 'Sales of May?' }, { by: 'you', text: 'Fifty.' }, { by: 'you', text: 'Shall I go on?' },
  ]);
});

it('takes a question after an answer for a new one, though it is or begins with the one before', () => {
  const said = new Said();
  said.hear({ person: 'Sales', model: '' });
  said.hear({ person: 'Sales', model: 'Fifty.' });
  said.hear({ person: 'Sales', model: '' });
  said.hear({ person: 'Sales', model: 'Still fifty.' });
  said.hear({ person: 'Sales no,', model: '' });
  // The rest of the writing comes after the answer began.
  said.hear({ person: 'Sales no,', model: 'Seven.' });
  said.hear({ person: 'Sales no, profit', model: 'Seven.' });
  expect(lines(said)).toEqual([
    { by: 'person', text: 'Sales' }, { by: 'you', text: 'Fifty.' }, { by: 'person', text: 'Sales' }, { by: 'you', text: 'Still fifty.' },
    { by: 'person', text: 'Sales no, profit' }, { by: 'you', text: 'Seven.' },
  ]);
});

it('takes the same words of another talk for new ones', () => {
  const said = new Said();
  said.hear({ person: 'Next', model: '' });
  said.end();
  said.hear({ person: 'Next', model: '' });
  expect(lines(said)).toHaveLength(2);
});

it('lets the oldest go when it grows long, and keeps the newest', () => {
  const said = new Said();
  for (let i = 0; i < 100; i++) said.hear({ person: `${i} ${'x'.repeat(500)}`, model: '' });
  const kept = lines(said);
  expect(kept.reduce((n, l) => n + l.text.length, 0)).toBeLessThanOrEqual(12_000);
  expect(kept.at(-1)!.text).toMatch(/^99 /);
});

// incident — 2026-12-30: a talk whose connection was lost right after a request was handed on was called again, and an unclear word had the
// voice hand the same request on once more: nothing told the new model that the agent had it.
it('tells the next model what was handed on, behind the words that asked for it, and keeps it out of the talk that people read', () => {
  const onLine = vi.fn();
  const said = new Said(onLine);
  said.hear({ person: 'Draw the sales of May', model: '' });
  said.handOn('Draw the sales of May as a chart');
  said.hear({ person: 'Draw the sales of May', model: 'I am on it' });
  expect(lines(said)).toEqual([
    { by: 'person', text: 'Draw the sales of May' }, { by: 'you', handedOn: 'Draw the sales of May as a chart' }, { by: 'you', text: 'I am on it' },
  ]);
  expect(onLine.mock.calls.map(([line]) => line.text)).not.toContain('Draw the sales of May as a chart');
  // The page that is loaded anew takes it along.
  expect(lines(new Said(undefined, JSON.parse(JSON.stringify(said.all))))).toEqual(lines(said));
});

it('puts words that are written down only after they were handed on before that, so that they are not asked for again', () => {
  const said = new Said();
  said.hear({ person: '', model: 'I am listening' });
  said.hear({ person: '', model: '' });
  said.handOn('Draw a chart');
  said.handOn('Tell me the weather');
  said.hear({ person: '', model: 'On it' });
  said.hear({ person: 'A chart, and the weather', model: 'On it' });
  said.hear({ person: '', model: '' });
  said.hear({ person: 'Thanks', model: '' });
  expect(lines(said)).toEqual([
    { by: 'you', text: 'I am listening' }, { by: 'person', text: 'A chart, and the weather' }, { by: 'you', handedOn: 'Draw a chart' }, { by: 'you', handedOn: 'Tell me the weather' },
    { by: 'you', text: 'On it' }, { by: 'person', text: 'Thanks' },
  ]);
});
