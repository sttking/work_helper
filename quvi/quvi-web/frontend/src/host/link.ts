/** The longest address the host puts to the person; one past it is refused, never cut short. */
export const MAX_LINK_CHARS = 2048;

const LINK_SCHEMES: ReadonlySet<string> = new Set(['https:', 'http:']);

/**
 * Reads a `ui/open-link` request: the address as the browser will open it, or why it is refused. Only an absolute web address
 * without a login in it passes — `javascript:`, `data:`, `blob:` and `file:` addresses run or read something instead of showing
 * a page.
 */
export function readAppLink(params: unknown): { url: string } | { refused: string } {
  const raw = (params as { url?: unknown } | null | undefined)?.url;
  if (typeof raw !== 'string' || raw.trim() === '') return { refused: 'ui/open-link takes a url' };
  if (raw.length > MAX_LINK_CHARS) return { refused: 'The address is longer than the host opens' };
  let parsed: URL;
  try {
    parsed = new URL(raw.trim());
  } catch {
    return { refused: 'The address is not an absolute web address' };
  }
  if (!LINK_SCHEMES.has(parsed.protocol)) return { refused: `An address of this kind is not opened: ${parsed.protocol}` };
  if (parsed.username !== '' || parsed.password !== '') return { refused: 'An address with a login in it is not opened' };
  return { url: parsed.href };
}

export type OpenOutcome = 'opened' | 'declined';

function openTab(url: string): void {
  // noopener and noreferrer: the page that opens is a stranger to the console and learns neither its address nor its window.
  window.open(url, '_blank', 'noopener,noreferrer');
}

/** Opens one app link in a new tab, only once the person approves it in the console's own dialog. */
export async function openAppLink(url: string, ask: (url: string) => Promise<boolean>, open: (url: string) => void = openTab): Promise<OpenOutcome> {
  if (!(await ask(url))) return 'declined';
  open(url);
  return 'opened';
}
