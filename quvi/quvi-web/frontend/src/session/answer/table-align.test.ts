// Digits compare by eye only when they end on one line, so a number column stands right whatever alignment the answer wrote.
// A centered text column stands left, so every answer's table has one shape.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import markedSource from '@vendor/shared-js/vendor/marked.min.js?raw';
import { afterEach, beforeAll, expect, test } from 'vitest';
import { renderMarkdown } from './markdown-renderer';

beforeAll(() => {
  // The vendor script is a UMD that stands `marked` on the global — what the page's <script> does.
  (0, eval)(markedSource);
  const sheet = document.createElement('style');
  sheet.textContent = readFileSync(join(__dirname, 'answer.css'), 'utf8');
  document.head.append(sheet);
});

afterEach(() => { document.body.innerHTML = ''; });

const aligns = (rule: string) => {
  document.body.innerHTML = renderMarkdown(`| Store | Visits |\n|${rule}|${rule}|\n| A | 1,204 |\n| B | 7 |`);
  return [...document.querySelectorAll('tr')].map((tr) => [...tr.cells].map((cell) => getComputedStyle(cell).textAlign));
};

test.each(['---', ':--', ':-:'])('with %s the text column stands left and the number column right, head included', (rule) => {
  expect(aligns(rule)).toEqual([['left', 'right'], ['left', 'right'], ['left', 'right']]);
});

test('a text column the answer set right stays right', () => {
  expect(aligns('--:')).toEqual([['right', 'right'], ['right', 'right'], ['right', 'right']]);
});
