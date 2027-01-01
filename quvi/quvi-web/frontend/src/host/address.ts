import { appIdOf } from '../apps';

/**
 * An app's in-app address as the console keeps it: in the fragment of the app's own console address (`/app/<id>#<address>`).
 * The host only ever writes it there with a same-document replace and hands it back to the app — it never navigates to it.
 */
export const MAX_APP_ADDRESS_LENGTH = 2048;

// A path with its query and fragment, in characters a URL carries as they are: `%` only as an escape, nothing a browser would
// rewrite (space, quotes, `<>`, `\`, non-ASCII), and never `//` or `/\` at the start — a browser reads those as another host.
const ADDRESS = /^\/(?![/\\])(?:[A-Za-z0-9\-._~!$&'()*+,;=:@/?#]|%[0-9A-Fa-f]{2})*$/;

/** The value as an in-app address, or null when it is not one. */
export function appAddressOf(value: unknown): string | null {
  if (typeof value !== 'string' || value.length > MAX_APP_ADDRESS_LENGTH || !ADDRESS.test(value)) return null;
  return value;
}

/** The in-app address a console fragment holds (`location.hash`), or null. */
export function appAddressInHash(hash: string): string | null {
  return appAddressOf(hash.startsWith('#') ? hash.slice(1) : hash);
}

/**
 * Writes the address into the console's fragment in place of the one there; null drops the fragment, so a refresh opens the
 * app's first screen rather than a place the app has left. Once the console shows another screen, nothing is written.
 */
export function showAppAddress(appId: string, address: string | null): void {
  const { pathname, search, hash } = window.location;
  const next = address === null ? '' : `#${address}`;
  if (appIdOf(pathname) !== appId || hash === next) return;
  // Replace, never push: each in-app move already adds a step to the frame's own history, which back walks; a second step
  // here would need two presses per move, and an app could fill the person's back button.
  window.history.replaceState(window.history.state, '', `${pathname}${search}${next}`);
}
