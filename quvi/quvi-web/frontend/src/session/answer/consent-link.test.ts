// invariant — a turn that needs the person's consent to an MCP server ends with an answer carrying the consent link; that
// answer is drawn as the answer markdown is, and the bare link in it becomes a link the person can press, opening a new
// window, with its query intact.
import markedSource from '@vendor/shared-js/vendor/marked.min.js?raw';
import { beforeAll, expect, test } from 'vitest';
import { renderMarkdown } from './markdown-renderer';

beforeAll(() => {
  // The vendor script is a UMD that stands `marked` on the global — what the page's <script> does.
  (0, eval)(markedSource);
});

test('the consent answer shows its link as a link that opens a new window', () => {
  const link = 'https://console.example/api/mcp-oauth/authorize?ticket=mcp-consent.eyJoIjoidCJ9.Ab_c-1';
  const html = renderMarkdown(`MCP 도구 'data.example' 사용에는 계정 연결이 필요합니다. 다음 링크에서 인증하세요: ${link}`);

  const anchor = new DOMParser().parseFromString(html, 'text/html').querySelector('a');
  expect(anchor?.getAttribute('href')).toBe(link);
  expect(anchor?.getAttribute('target')).toBe('_blank');
  expect(anchor?.textContent).toBe(link);
});
