// Ported from web_quvi Nl2sqlEnvelopeMapperTest (aCardTheAnswerPointsAtStandsWhereItWasPointedAtAndTheMarkerLeavesTheText,
// aFilledSentenceBecomesADataResponsePartBeforeTheAnswerText).
// invariant — where the answer's text points at a data response, that sentence stands; one it does not point at stands before
// the text; a marker of an unknown or already placed id leaves the text. While the answer is still arriving a card does not jump
// from before the text to its place, and the half of a marker is not shown.
import { expect, test } from 'vitest';
import type { Row } from '../reducer';
import type { DataResponseEntry } from '../types';
import { answerTextOf, cardBook, piecesOf } from './data-response';

const one: DataResponseEntry = { type: 'dataResponse', id: 'dr_1', text: 'Card one.' };
const two: DataResponseEntry = { type: 'dataResponse', id: 'dr_2', text: 'Card two.' };
const byId = new Map([['dr_1', one], ['dr_2', two]]);
const shape = (pieces: ReturnType<typeof piecesOf>) => pieces.map((p) => p.kind === 'card' ? `card:${p.card.id}` : `text:${p.text}`);

test('a card the answer points at stands there, the others before the text, and a repeated or unknown marker leaves', () => {
  const text = 'First.\n\n[[data_response:dr_2]]\n\n[[data_response:dr_2]] [[data_response:dr_9]]Then it fell.';
  expect(shape(piecesOf(text, text, [one, two], byId, false)))
    .toEqual(['card:dr_1', 'text:First.', 'card:dr_2', 'text:Then it fell.']);
});

test('an answer with no card and no marker stays one piece of text, untouched', () => {
  expect(piecesOf('  as written  ', '  as written  ', [], new Map(), false)).toEqual([{ kind: 'text', text: '  as written  ' }]);
});

test('a card the answer will point at but has not reached yet is not drawn, and is not drawn before the text either', () => {
  const full = 'Sales fell.\n\n[[data_response:dr_1]]\n\nSo be it.';
  expect(shape(piecesOf('Sales fell.\n\n[[data_resp', full, [one], byId, true))).toEqual(['text:Sales fell.']);
  expect(shape(piecesOf('Sales fell.\n\n[[data_response:dr_1', full, [one], byId, true))).toEqual(['text:Sales fell.']);
  expect(shape(piecesOf('Sales fell.\n\n[[data_response:dr_1]]', full, [one], byId, true))).toEqual(['text:Sales fell.', 'card:dr_1']);
});

test('a bracket that is not the start of a marker stays in the text while the answer arrives', () => {
  expect(shape(piecesOf('see [1] and [x', 'see [1] and [x]', [], new Map(), true))).toEqual(['text:see [1] and [x']);
});

test('the copied answer is the text without cards and markers, pieces apart by a blank line', () => {
  expect(answerTextOf('First.\n\n[[data_response:dr_2]]\n\nThen.')).toBe('First.\n\nThen.');
  expect(answerTextOf('[[data_response:dr_2]]')).toBe('');
});

const row = (key: string, workflowId: string, entry: Row['entry']): Row => ({ key, workflowId, entry });
const message = (id: string, phase?: 'commentary' | 'final') => ({ type: 'agentMessage' as const, id, text: 't', phase });

test('a card belongs to the answer of its turn — the last message that is not a commentary — and waits while the turn runs with none', () => {
  const entries = [
    row('c1', 't1', one),
    row('m1', 't1', message('m1', 'commentary')),
    row('m2', 't1', message('m2', 'final')),
    row('c2', 't2', two),
  ];
  const book = cardBook(entries, 't2');
  expect([...book.held].sort()).toEqual(['c1', 'c2']);
  expect(book.own.get('m2')).toEqual([one]);
  expect(book.own.has('m1')).toBe(false);
  // The turn ended with no answer: the card is a row of its own.
  expect([...cardBook(entries, null).held]).toEqual(['c1']);
});

test('a card an earlier message of the turn points at stands there and not again in the answer', () => {
  const asked = { ...message('m1'), text: '[[data_response:dr_1]]\n\nWhich region?' };
  const book = cardBook([row('c1', 't1', one), row('m1', 't1', asked), row('c2', 't1', two), row('m2', 't1', message('m2'))], null);
  expect(book.own.get('m2')).toEqual([two]);
  expect([...book.held].sort()).toEqual(['c1', 'c2']);
});
