// Ported from web_quvi js/quvibot/quvibot.js (foldLongPaste / expandPastes):
// long pasted text (>800 chars or >10 lines) folds into a compact token chip so the composer stays readable and fast,
// while expanding back to the full text on submit or when the chip is clicked.

export const PASTE_CHARS = 800;
export const PASTE_LINES = 10;

export function shouldFoldPaste(text: string): boolean {
  return text.length > PASTE_CHARS || text.split('\n').length > PASTE_LINES;
}

export function normalizePastedText(text: string): string {
  return text.replace(/\r\n?/g, '\n').replace(/\n+$/, '');
}

export function expandPastes(value: string, pastes: ReadonlyMap<string, string>): string {
  let out = value;
  pastes.forEach((content, token) => {
    out = out.split(token).join(content);
  });
  return out;
}

export function activePasteTokens(value: string, pastes: ReadonlyMap<string, string>): string[] {
  const shown: string[] = [];
  pastes.forEach((_content, token) => {
    if (value.includes(token)) shown.push(token);
  });
  return shown;
}
