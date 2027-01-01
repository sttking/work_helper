// What the approval window shows must be what runs. A command or file content from a tool call may carry characters
// that hide or reorder text (carriage returns, escape sequences, bidirectional overrides, zero-width marks); they are
// shown as visible escapes so the person reads every byte that is executed.

const HIDDEN = /[\u0000-\u0008\u000b-\u001f\u007f-\u009f­؜᠎​-‏‪-‮⁠-⁤⁦-⁯﻿]/g;

function escape(ch: string): string {
  const code = ch.codePointAt(0)!;
  return code <= 0xff ? `\\x${code.toString(16).padStart(2, "0")}` : `\\u{${code.toString(16)}}`;
}

/** `s` with every hidden or reordering character replaced by `\xNN` / `\u{NNNN}`; newlines and tabs stay. */
export function visible(s: string): string {
  return s.replace(HIDDEN, escape);
}

/** Whether `s` holds any character `visible` would escape — the window says so above the text. */
export function hasHidden(s: string): boolean {
  HIDDEN.lastIndex = 0;
  const found = HIDDEN.test(s);
  HIDDEN.lastIndex = 0;
  return found;
}
