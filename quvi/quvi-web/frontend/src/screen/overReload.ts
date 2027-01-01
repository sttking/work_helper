// What this tab hands to itself over a reload: the text not sent, always; and after a reload that was asked for in words, also where the
// person was and the voice they talk with. It stands in the tab's own store from the moment the page goes until the next one begins,
// which takes it out whatever it then does with it. A page that is opened in any other way is given nothing: the tab may be another person's.

const KEY = 'quring.over-reload';
/** A page that took longer to come was not waited for. */
const FRESH_MS = 30_000;

type Part = 'drafts' | 'place' | 'voice' | 'anew';
/** Called as the page goes, so at once. `asked`: the reload was asked for in words. Undefined when there is nothing to hand on. */
type Give = (asked: boolean) => unknown;

const givers = new Map<Part, Give>();
let isAsked = false;

interface Handed { at: number; parts: Partial<Record<Part, unknown>> }

function take(): Handed | null {
  try {
    const raw = sessionStorage.getItem(KEY);
    sessionStorage.removeItem(KEY);
    const [how] = performance.getEntriesByType('navigation') as PerformanceNavigationTiming[];
    const handed = JSON.parse(raw ?? 'null') as Handed | null;
    return handed && how?.type === 'reload' && isFresh(handed) ? handed : null;
  } catch {
    return null;
  }
}
const isFresh = ({ at }: Handed) => Math.abs(Date.now() - at) < FRESH_MS;

const came = take();

/** Once. @param now only while the reload was a moment ago: for what a person expects of the page that has just come, and of no later one */
export function handedOver<T>(part: Part, now = false): T | undefined {
  const value = came?.parts[part] as T | undefined;
  if (came) delete came.parts[part];
  return came && now && !isFresh(came) ? undefined : value;
}

/** Until the returned is called. */
export function givesOver(part: Part, give: Give): () => void {
  givers.set(part, give);
  return () => { if (givers.get(part) === give) givers.delete(part); };
}

/** False when this browser keeps nothing. */
export function writeOver(asked: boolean): boolean {
  const parts = Object.fromEntries([...givers].map(([part, give]) => [part, give(asked)]).filter(([, value]) => value !== undefined));
  try {
    if (Object.keys(parts).length > 0) sessionStorage.setItem(KEY, JSON.stringify({ at: Date.now(), parts } satisfies Handed));
    else sessionStorage.removeItem(KEY);
    isAsked = asked;
    return true;
  } catch {
    return false;
  }
}

window.addEventListener('pagehide', () => { if (!isAsked) writeOver(false); });
