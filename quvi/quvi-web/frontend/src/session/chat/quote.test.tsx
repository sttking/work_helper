import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { QUOTE_MAX, quoteOf, SaidWords, splitQuote, withQuote } from './quote';

// invariant — a quoted message goes into the input as plain `> …` lines of at most 200 characters, apart from what is written under it,
// and calls nobody; only that shape is drawn as a quote, so long `>` text a person pasted is never cut short.

afterEach(cleanup);

test('the quote is the words without their markup, a line each', () => {
  expect(quoteOf('## Result\n\n- **Branch A** sold `120`\n- see [the report](https://example.com/r)\n\n```sql\nSELECT snake_case_name\n```'))
    .toBe('> Result\n> Branch A sold 120\n> see the report\n> SELECT snake_case_name');
  expect(quoteOf('| branch | sold |\n|---|---:|\n| A | 120 |')).toBe('> branch · sold\n> A · 120');
  expect(quoteOf('2 * 3 * 4 = 24')).toBe('> 2 * 3 * 4 = 24');
});

test('a long one is cut to the limit without breaking a character', () => {
  const shown = quoteOf('😀'.repeat(300)).slice(2);
  expect(shown.length).toBeLessThanOrEqual(QUOTE_MAX);
  expect(shown).toMatch(/^(😀)+…$/u);
  expect(splitQuote(withQuote('', '가'.repeat(500))).quote).toHaveLength(QUOTE_MAX);
});

test('a name in the quote no longer calls anyone, and an address stays whole', () => {
  expect(quoteOf('@Quring ask [@Bob](person:bob) at bob@example.com')).toBe('> Quring ask Bob at bob@example.com');
});

test('the quote goes before what is already written, and a second one takes the place of the first', () => {
  const once = withQuote('my words', 'first');
  expect(once).toBe('> first\n\nmy words');
  expect(withQuote(once, 'second')).toBe('> second\n\nmy words');
  expect(withQuote('my words', '```\n```')).toBe('my words');
});

test('a sent quote stands apart from the words under it', () => {
  render(<SaidWords text={'> one\n> two\n\nthis one'} own={(words) => <p data-testid="own">{words}</p>} />);
  expect(screen.getByTestId('quoted').textContent).toBe('one\ntwo');
  expect(screen.getByTestId('own').textContent).toBe('this one');
});

test('a quote keeps its gap to bare words under it, and has none when it stands alone', () => {
  const { rerender } = render(<SaidWords text={'> one\n\nbare words'} />);
  expect(screen.getByTestId('quoted').className).toBe('message-quote');
  rerender(<SaidWords text="> one" />);
  expect(screen.getByTestId('quoted').className).toBe('message-quote message-quote--alone');
});

test('what a person wrote with `>` themselves is left as it is', () => {
  for (const text of [`> ${'pasted '.repeat(60)}\n\nsee this`, '> a\nstill the same paragraph', 'a > b']) {
    expect(splitQuote(text)).toEqual({ quote: '', rest: text });
  }
});
