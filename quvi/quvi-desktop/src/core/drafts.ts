// What stands unsent in a console page's inputs, by conversation, kept over the app's own restart into a new version
// (main/drafts.ts). The page gives it and gets it back; the app only carries it.

export type Drafts = Record<string, string>;

/** Together, in characters: far above what a person types, and little for the one file it is kept in. */
const AT_MOST = 1_000_000;

/** The page's word, checked. A text past the limit is left out. */
export function parseDrafts(raw: unknown): Drafts {
  if (raw === null || typeof raw !== "object" || Array.isArray(raw)) return {};
  const out: Drafts = Object.create(null) as Drafts;
  let left = AT_MOST;
  for (const [key, text] of Object.entries(raw)) {
    if (typeof text !== "string" || text === "" || key.length + text.length > left) continue;
    out[key] = text;
    left -= key.length + text.length;
  }
  return { ...out };
}
