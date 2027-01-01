import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { linkify, linkifyCard, plainCard } from './linkify';

afterEach(cleanup);

test('renders http and https URLs as external links and leaves surrounding text intact', () => {
  render(<p>{linkify('참고: https://example.com/a?x=1&y=2 그리고 http://localhost:8080/test.')}</p>);
  const links = screen.getAllByRole('link');
  expect(links).toHaveLength(2);
  expect(links[0].getAttribute('href')).toBe('https://example.com/a?x=1&y=2');
  expect(links[0].getAttribute('target')).toBe('_blank');
  expect(links[0].getAttribute('rel')).toBe('noopener noreferrer');
  expect(links[1].getAttribute('href')).toBe('http://localhost:8080/test');
});

test('trims unmatched closing parentheses but keeps balanced ones in URLs', () => {
  render(<p>{linkify('(https://en.wikipedia.org/wiki/URL_(disambiguation))')}</p>);
  const link = screen.getByRole('link');
  expect(link.getAttribute('href')).toBe('https://en.wikipedia.org/wiki/URL_(disambiguation)');
});

test('trims punctuation and an unmatched parenthesis in either order', () => {
  const { container } = render(<p>{linkify('(https://example.com/a.) (https://example.com/b).')}</p>);
  expect(screen.getAllByRole('link').map((a) => a.getAttribute('href'))).toEqual(['https://example.com/a', 'https://example.com/b']);
  expect(container.textContent).toBe('(https://example.com/a.) (https://example.com/b).');
});

test('does not linkify non-http schemes', () => {
  render(<p>{linkify('javascript:alert(1) mailto:a@b.com')}</p>);
  expect(screen.queryAllByRole('link')).toHaveLength(0);
});

test('a card draws a labelled https address as its label with the host beside it, and leaves the rest as linkify does', () => {
  const { container } = render(<p>{linkifyCard('본문 [app #12](https://github.com/acme/app/pull/12) · https://acme.example/x 끝')}</p>);
  const [labelled, bare] = [...container.querySelectorAll('a')];
  expect([labelled.textContent, labelled.getAttribute('href'), labelled.rel, labelled.target]).toEqual(['app #12', 'https://github.com/acme/app/pull/12', 'noopener noreferrer', '_blank']);
  expect(bare.textContent).toBe('https://acme.example/x');
  expect(container.textContent).toBe('본문 app #12 (github.com) · https://acme.example/x 끝');
});

test('a label cannot hide where it leads, and only https is taken as one', () => {
  const { container } = render(<p>{linkifyCard('[https://bank.example](https://evil.example/a) [x](javascript:alert) [y](http://plain.example/)')}</p>);
  expect(container.textContent).toContain('https://bank.example (evil.example)');
  expect([...container.querySelectorAll('a')].map((a) => a.protocol)).toEqual(['https:', 'http:']);
  expect(container.textContent).toContain('[x](javascript:alert)');
});

test('where nothing can be pressed the label stands alone', () => {
  expect(plainCard('고칠 곳 [app #12](https://github.com/acme/app/pull/12)')).toBe('고칠 곳 app #12');
});
