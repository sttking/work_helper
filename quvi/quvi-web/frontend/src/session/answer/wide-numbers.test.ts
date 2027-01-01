// A number of three digits or more is wider than the column its list keeps, so its item says how many digits it has and the
// sheet (chat/messages.css) sets that item's text further in. jsdom lays nothing out: this holds the mark, not the place.
import markedSource from '@vendor/shared-js/vendor/marked.min.js?raw';
import { beforeAll, expect, test } from 'vitest';
import { renderMarkdown } from './markdown-renderer';

beforeAll(() => {
  // The vendor script is a UMD that stands `marked` on the global — what the page's <script> does.
  (0, eval)(markedSource);
});

const digits = (markdown: string) =>
  [...new DOMParser().parseFromString(renderMarkdown(markdown), 'text/html').querySelectorAll('li')].map((li) => li.getAttribute('data-digits'));

test('items are marked from three digits on, counted from where the list starts', () => {
  expect(digits('98. a\n99. b\n100. c\n101. d')).toEqual([null, null, '3', '3']);
  expect(digits('2026. a')).toEqual(['4']);
});

test('bullets and an inner list keep their own count', () => {
  expect(digits('- a\n- b')).toEqual([null, null]);
  expect(digits('100. a\n     1. b')).toEqual(['3', null]);
});
