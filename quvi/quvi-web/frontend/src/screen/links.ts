import { nameOf, outside, roots, usable } from './hands';

// The links on the screen that lead out of the console, with their addresses. The voice cannot open them, but a person asks it to put one
// somewhere or to hand it on, and the name of a link does not tell where it leads.

const MAX_LINKS = 30;
const MAX_ADDRESS = 500;

export function linksNow(): { name: string; address: string }[] {
  const seen = new Set<string>();
  return roots().flatMap((root) => [...root.querySelectorAll<HTMLAnchorElement>('a[href]')])
    .filter((el) => /^https?:$/.test(el.protocol) && el.origin !== window.location.origin && el.href.length <= MAX_ADDRESS && usable(el) && outside(el) === 0)
    .filter((el) => !seen.has(el.href) && seen.add(el.href))
    .slice(0, MAX_LINKS).map((el) => ({ name: nameOf(el), address: el.href }));
}
