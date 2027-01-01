// Which button of a window the person means by the words they said. Bundled into the page, so nothing of Node is reached from here.
const plain = (s: string) => s.normalize("NFC").toLowerCase().replace(/[^\p{L}\p{N}]+/gu, "");

/** The one button that is called `name` — by its words, or by what it answers. Null when none is, or several. */
export function buttonCalled<T extends { name: string; answers?: string }>(buttons: readonly T[], name: string): T | null {
  const wanted = plain(name);
  if (wanted === "") return null;
  const same = buttons.filter((b) => plain(b.name) === wanted);
  const found = same.length > 0 ? same : buttons.filter((b) => b.answers === name);
  return found.length === 1 ? found[0]! : null;
}
