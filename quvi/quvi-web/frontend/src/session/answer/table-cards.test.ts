// invariant — on a phone a table of words is read row by row without moving it sideways, and a table of numbers stays a table to
// compare down its columns. jsdom lays nothing out: this holds which table is marked and what each cell is called, not the look.
import markedSource from '@vendor/shared-js/vendor/marked.min.js?raw';
import { beforeAll, expect, test } from 'vitest';
import { renderMarkdown } from './markdown-renderer';

beforeAll(() => {
  // The vendor script is a UMD that stands `marked` on the global — what the page's <script> does.
  (0, eval)(markedSource);
});

const draw = (markdown: string) => new DOMParser().parseFromString(renderMarkdown(markdown), 'text/html');
const asCards = (markdown: string) => draw(markdown).querySelector('.message-markdown__table--cards') !== null;

const WORDS = '| 이름 | 설명 | 항목 |\n|---|---|---|\n| `sales_monthly` | 지점별 월 매출을 모은 요약표 | 매출액, `orders`, 환불액 |';

test('a wide table of words names each value after its column and keeps its cells', () => {
  const page = draw(WORDS);
  expect(page.querySelector('.message-markdown__table--cards')).not.toBeNull();
  const cells = [...page.querySelectorAll('tbody td')];
  expect(cells.map((td) => td.getAttribute('data-label'))).toEqual([null, '설명', '항목']);
  expect(cells.map((td) => td.textContent)).toEqual(['sales_monthly', '지점별 월 매출을 모은 요약표', '매출액, orders, 환불액']);
  // One box a value: loose text beside code would fall into grid cells of its own.
  expect(cells.map((td) => td.childNodes.length)).toEqual([1, 1, 1]);
});

test.each([
  ['mostly numbers', '| 지점 | 1월 | 2월 | 3월 |\n|---|---|---|---|\n| 이름이 아주 길고 긴 어느 지점 | 1,200,000 | 3,400,000 | 5% |'],
  ['two columns', '| 이름 | 설명 |\n|---|---|\n| a | 지점별 월 매출을 모은 아주 긴 요약표의 설명 |'],
  ['short words', '| 이름 | 지역 | 상태 |\n|---|---|---|\n| A | 서울 | 정상 |'],
  ['no rows yet', '| 이름 | 설명 | 항목 |\n|---|---|---|'],
])('stays a table: %s', (_, markdown) => {
  expect(draw(markdown).querySelector('table')).not.toBeNull();
  expect(asCards(markdown)).toBe(false);
});
