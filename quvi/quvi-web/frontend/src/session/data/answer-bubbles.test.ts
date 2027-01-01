// invariant — an answer is parted into bubbles only where the agent marked it, the mark is never shown, not even half of it while
// the answer comes in, and the same letters inside code are ordinary text. The server joins by the same rule (quring-agent
// AnswerBubblesTest holds the same cases).
// Rule: CNM-I31
import { expect, test } from 'vitest';
import { BUBBLE_MARK, bubblesOf } from './answer-bubbles';
import { answerTextOf, bubbleTextsOf, piecesOf } from './data-response';
import type { DataResponseEntry } from '../types';

test('an answer is parted at the mark, and one without it stays as written', () => {
  expect(bubblesOf('하나.\n\n[[new_bubble]]\n\n둘.')).toEqual(['하나.', '둘.']);
  expect(bubblesOf('하나.\n**[[new_bubble]]**\n둘.')).toEqual(['하나.', '둘.']);
  expect(bubblesOf('하나. [[new_bubble]] 둘.')).toEqual(['하나.', ' 둘.']);
  expect(bubblesOf('  # 제목\n\n글\n\n## 제목\n\n글  ')).toEqual(['  # 제목\n\n글\n\n## 제목\n\n글  ']);
});

test('a mark with nothing on one side makes no empty bubble', () => {
  expect(bubblesOf('[[new_bubble]]\n하나.\n[[new_bubble]]\n[[new_bubble]]\n')).toEqual(['하나.']);
  expect(bubblesOf('[[new_bubble]]')).toEqual(['']);
});

test('the same letters inside code are text', () => {
  const block = '보기:\n```\n[[new_bubble]]\n```\n끝.';
  expect(bubblesOf(block)).toEqual([block]);
  expect(bubblesOf('표시는 `[[new_bubble]]` 입니다.')).toEqual(['표시는 `[[new_bubble]]` 입니다.']);
  expect(bubblesOf('~~~\n[[new_bubble]]\n~~~\n[[new_bubble]]\n둘.')).toEqual(['~~~\n[[new_bubble]]\n~~~', '둘.']);
});

test('at no point of its coming in does an answer show a piece of the mark, nor does a bubble that stood change its number', () => {
  const full = `첫 답 [1] 입니다.\n\n${BUBBLE_MARK}\n\n둘째 답입니다.\n\n**${BUBBLE_MARK}**\n\n셋째.`;
  let count = 1;
  for (let n = 0; n <= full.length; n++) {
    const shown = bubblesOf(full.slice(0, n), true);
    expect(shown.join('\n')).not.toMatch(/\[\[|\]\]|new_|\*/);
    expect(shown.length).toBeGreaterThanOrEqual(count);
    count = shown.length;
  }
  expect(count).toBe(3);
});

test('the whole answer reads as one text, and a card that stood in one bubble does not stand again in the next', () => {
  expect(answerTextOf('하나.\n\n[[new_bubble]]\n\n[[data_response:dr_1]]\n\n둘.')).toBe('하나.\n\n둘.');
  expect(bubbleTextsOf('하나.\n[[new_bubble]]\n[[data_response:dr_1]]')).toEqual(['하나.']);
  const card: DataResponseEntry = { type: 'dataResponse', id: 'dr_1', text: 'Card.' };
  const [first, second] = bubblesOf('[[data_response:dr_1]]\n[[new_bubble]]\n둘.\n\n[[data_response:dr_1]]');
  expect(piecesOf(second, second, [], new Map([['dr_1', card]]), false, first)).toEqual([{ kind: 'text', text: '둘.' }]);
});
