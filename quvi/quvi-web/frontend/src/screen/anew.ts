import { showAlert } from '../components/Toast';
import { t } from '../i18n';
import { givesOver, handedOver } from './overReload';

// What a reload does not do: every file this page has drawn on is fetched from the server again and takes the place of the kept one. Files
// with a name of their own for every version need none of it; those that keep their name, as the SQL editor's do, may stand there old.

const FETCH_MS = 10_000;
const AT_ONCE = 8;
/** More than a browser remembers unasked. */
performance.setResourceTimingBufferSize?.(2_000);

interface Anew { version: string; failed: number }
let fetched: Anew | undefined;
givesOver('anew', (asked) => (asked ? fetched : undefined));

/** The names of the files the screen begins with, which change with every version of it. */
function versionOf(page: Document): string {
  return [...page.querySelectorAll('script[src], link[rel="stylesheet"]')].map((el) => el.getAttribute('src') ?? el.getAttribute('href')).filter((at) => at?.startsWith('/assets/')).join(' ');
}
// Read as the page begins: a part drawn later brings a sheet of its own.
const version = versionOf(document);

/** What came of the reload this page is there by; undefined when none like it was asked for. */
const before = handedOver<Anew>('anew', true);
export const cameAnew: { isNew: boolean; failed: number } | undefined = before && { isNew: before.version !== version, failed: before.failed };

function ownFiles(): string[] {
  const urls = performance.getEntriesByType('resource').map(({ name }) => new URL(name, window.location.href));
  return [...new Set(urls.filter((at) => at.origin === window.location.origin && !at.pathname.startsWith('/api/') && !at.pathname.startsWith('/apps-run/')).map((at) => at.href))];
}

async function get(url: string, until: AbortSignal): Promise<Response | null> {
  try {
    const answer = await fetch(url, { cache: 'reload', signal: until });
    // A file is kept once it was read to its end.
    await answer.clone().arrayBuffer();
    return answer;
  } catch {
    return null;
  }
}

// The server of a newer version has the files named for the one before no more, and the new page asks for none of them.
const isLeftBehind = (url: string, { status }: Response) => status === 404 && new URL(url).pathname.startsWith('/assets/');

/** False when the server does not even give the page: then loading it anew would leave the person with none. */
export async function fetchAnew(): Promise<boolean> {
  const until = AbortSignal.timeout(FETCH_MS);
  const page = await get('/', until);
  if (!page?.ok || !page.headers.get('content-type')?.includes('text/html')) return false;
  const files = ownFiles();
  let failed = 0;
  await Promise.all(Array.from({ length: AT_ONCE }, async () => {
    for (let file = files.shift(); file !== undefined; file = files.shift()) {
      const answer = await get(file, until);
      if (!answer || (!answer.ok && !isLeftBehind(file, answer))) failed += 1;
    }
  }));
  fetched = { version, failed };
  return true;
}

/** Says on the screen what came of it, also to who asked in the chat. */
export function tellCameAnew(): void {
  if (!cameAnew) return;
  if (cameAnew.failed > 0) showAlert(t('screen.anew.some', { count: cameAnew.failed }), 'warning');
  else showAlert(t(cameAnew.isNew ? 'screen.anew.new' : 'screen.anew.same'));
}
