// Ported from web_quvi chat-data-response-markdown.test.mjs.
// incident — 2026-11-19, after the result table was no longer shown, a markdown table the model wrote into the MakeDataResponse
// sentence showed as the characters `| a | b |` in the value card. The card's text is drawn as markdown like the answer's, and a
// filled value stays a value mark carrying its expression, inside a table cell too.
import markedSource from '@vendor/shared-js/vendor/marked.min.js?raw';
import { beforeAll, expect, test } from 'vitest';
import { dataResponseHtml } from './data-response';

beforeAll(() => {
  // The vendor script is a UMD that stands `marked` on the global — what the page's <script> does.
  (0, eval)(markedSource);
});

test('a filled markdown table stands as a table and its values carry their expression inside the cells', () => {
  const html = dataResponseHtml({
    text: '',
    parts: [
      { text: '| 지사 | 매출 |\n|---|---:|\n| A | ' },
      { text: '1,200', expression: "table1['amount'].iloc[0]" },
      { text: ' |\n| B | ' },
      { text: '3,400', expression: "table1['amount'].iloc[1]" },
      { text: ' |\n' },
    ],
  });
  expect(html).toMatch(/<table>/);
  expect(html).not.toMatch(/\|/);
  expect(html).toMatch(/<td[^>]*><span class="data-response-card__value" title="table1\['amount'\]\.iloc\[0\]">1,200<\/span><\/td>/);
  // 채운 값도 숫자 열 판정에 든다 — 두 번째 열이 오른쪽에 선다.
  expect(html).toMatch(/<td[^>]*class="is-numeric"[^>]*><span class="data-response-card__value"/);
  // 식의 따옴표가 속성 밖으로 새지 않는다 — DOM 이 다시 쓰는 길(표 꾸미기)을 지난 뒤에도 같다.
  expect(new DOMParser().parseFromString(html, 'text/html').querySelector('td .data-response-card__value')?.getAttribute('title'))
    .toBe("table1['amount'].iloc[0]");
  expect(html).not.toMatch(/|/);
});

test('a value is not read as markdown and does not leak as HTML', () => {
  const html = dataResponseHtml({
    text: '',
    parts: [{ text: '합계 ' }, { text: '*<b>1</b>*', expression: 'x' }, { text: '원' }],
  });
  expect(html).toMatch(/<span class="data-response-card__value" title="x">\*&lt;b&gt;1&lt;\/b&gt;\*<\/span>/);
  expect(html).not.toMatch(/<em>|<b>/);
});

test('without parts the text is drawn as markdown as it is', () => {
  expect(dataResponseHtml({ text: '**합계** 10' })).toMatch(/<strong>합계<\/strong> 10/);
});
