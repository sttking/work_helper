import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, test } from 'vitest';

// Three layout incidents of web_quvi's chat pane, locked on the sheets copied from it. jsdom lays nothing out, so each reads
// the rule itself, comments dropped.
const sheet = (name: string) => readFileSync(join(__dirname, name), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
const rule = (css: string, selector: string) => {
  const escaped = selector.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return new RegExp(`(?:^|\\n)${escaped} \\{([^}]*)\\}`).exec(css)?.[1];
};

// Ported from web_quvi chat-message-area-no-sideways-scroll.test.mjs.
// incident — 2026-12 (#9764): at 600px the message area scrolled 37px sideways, pushing the text out of the left edge.
// The message area scrolls only vertically.
describe('message area', () => {
  test('scrolls only vertically, so a wide element inside never pushes it sideways', () => {
    const area = rule(sheet('layout.css'), '.chat-message-area');
    expect(area).toBeDefined();
    expect(area).toMatch(/overflow-y: auto;/);
    expect(area).toMatch(/overflow-x: hidden;/);
  });
});

// Ported from web_quvi question-input-placeholder-one-line.test.mjs.
// incident — 2026-12 (#8591): in a narrow pane the follow-up placeholder wrapped and its second line hung on the input's
// bottom border. An empty input is one line high, so the placeholder stays on one line and ends in an ellipsis.
describe('input placeholder', () => {
  test('does not wrap and ends in an ellipsis on one line', () => {
    const css = sheet('input.css');
    const placeholder = rule(css, '.question-textarea::placeholder');
    expect(placeholder).toBeDefined();
    expect(placeholder).toMatch(/white-space: nowrap;/);
    expect(placeholder).toMatch(/overflow: hidden;/);
    // Chromium takes the placeholder's text-overflow from the input — without it on the input the glyphs are cut in half.
    expect(rule(css, '.question-textarea:placeholder-shown')).toMatch(/text-overflow: ellipsis;/);
  });
});

// Ported from web_quvi chat-toast-clears-composer.test.mjs.
// incident — 2026-12 (#9764): the toast after [Copy] covered the composer's send button at the bottom right for seconds.
// On the conversation screen the toast stands above the composer's height.
describe('toast over the composer', () => {
  test('the conversation screen lifts the toast at least the composer height off the bottom', () => {
    const lift = rule(sheet('layout.css'), 'html:has(#chatPane)');
    const bottom = /--toast-offset-bottom: ([\d.]+)rem;/.exec(lift ?? '');
    expect(bottom, 'the chat pane sets --toast-offset-bottom in rem').not.toBeNull();
    // one-line box 3rem + border + 0.5rem above and 0.75rem below the input
    expect(Number(bottom![1])).toBeGreaterThanOrEqual(4.5);
    const toast = readFileSync(join(__dirname, '../../components/toast.css'), 'utf8');
    expect(toast).toMatch(/\.toast-container \{[^}]*bottom: var\(--toast-offset-bottom/);
  });
});

// incident — 2026-12 (#12403): on a phone the buttons and chips stood beside the text and left it almost no width. The text has
// a row of its own there.
describe('composer on a phone', () => {
  test('gives the text a whole row, above the buttons', () => {
    const phone = /@media \(max-width: 767px\) \{([\s\S]*)\n\}/.exec(sheet('input.css'))?.[1] ?? '';
    expect(phone).toMatch(/\.question-form, \.question-form\.is-multiline \{ flex-wrap: wrap;/);
    expect(phone).toMatch(/\.question-form \.question-field \{ flex-basis: 100%; order: -1; \}/);
  });

  // The row wraps by the chips' base width, not by what they could shrink to — two chips once pushed send onto a third row.
  test('lets the chips shrink instead of wrapping the buttons', () => {
    const phone = /@media \(max-width: 767px\) \{([\s\S]*)\n\}/.exec(sheet('input.css'))?.[1] ?? '';
    expect(phone).toMatch(/\.question-model-btn \{ flex: 1 1 0;[^}]*max-width: max-content;/);
  });

  // At 360px the row leaves the answer button about 100px; the mention button would take half of it.
  test('writes the name of what answers on two lines, and gives it the mention button\'s room', () => {
    const phone = /@media \(max-width: 767px\) \{([\s\S]*)\n\}/.exec(sheet('input.css'))?.[1] ?? '';
    expect(phone).toMatch(/\.question-model-btn--sheet \.question-model-btn__label \{[^}]*-webkit-line-clamp: 2;/);
    expect(phone).toMatch(/\.question-mention-btn \{ display: none; \}/);
  });

  test('keeps the toast above both rows', () => {
    const lift = /@media \(max-width: 767px\) \{[^@]*html:has\(#chatPane\) \{ --toast-offset-bottom: ([\d.]+)rem; \}/.exec(sheet('layout.css'));
    // two rows of 2.75rem, their gap and padding, and the area's own padding and footnote
    expect(Number(lift?.[1])).toBeGreaterThanOrEqual(8.5);
  });
});

// The pencil shows only on approach, so the room it once kept inside the chip read as a blank after the sentence.
describe('follow-up chip', () => {
  test('has the same padding on both sides, and keeps room for the pencil only where the pencil always shows', () => {
    const css = sheet('messages.css');
    expect(rule(css, '.follow-up__send')).toMatch(/padding: \S+ \S+;/);
    const touch = [...css.matchAll(/@media \(hover: none\) \{([\s\S]*?)\n\}/g)].map((m) => m[1]).find((b) => b.includes('.follow-up__edit'));
    expect(touch).toMatch(/\.follow-up__send \{\s*padding-right: /);
    expect(touch).toMatch(/opacity: 1;/);
  });
});
