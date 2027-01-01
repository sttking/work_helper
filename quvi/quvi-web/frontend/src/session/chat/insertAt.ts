/** `text` 를 `value` 의 `at` 자리에 — 낱말과 맞닿으면 양쪽에 공백 하나. 그 뒤 커서 자리를 함께 돌려준다. */
export function insertAt(value: string, at: number, text: string): { value: string; caret: number } {
  const pos = Math.max(0, Math.min(at, value.length));
  const before = value.slice(0, pos);
  const after = value.slice(pos);
  const lead = before !== '' && !/\s$/.test(before) ? ' ' : '';
  const trail = after !== '' && !/^\s/.test(after) ? ' ' : '';
  const head = before + lead + text;
  return { value: head + trail + after, caret: head.length };
}
