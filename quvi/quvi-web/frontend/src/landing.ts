import type { AppSummary } from './apps';

/** What the console's root draws when a person has just signed in (QAP-C5). */
export type Landing =
  | { kind: 'conversation' }
  | { kind: 'open'; appId: string }
  | { kind: 'guide'; appId: string };

/**
 * No star (`starred` null): the conversation screen, as the root has always been (QAP-C5
 * row 1 — the choice of a guide there is the product owner's and not made). A star whose app the server no longer shows the
 * person (`found` null — it asked for that one app, never for the whole list): the guide, which keeps the star (row 2).
 * Otherwise the app opens (row 3).
 */
export function landingOf(starred: string | null, found: Pick<AppSummary, 'id'> | null): Landing {
  if (starred === null) return { kind: 'conversation' };
  return found === null ? { kind: 'guide', appId: starred } : { kind: 'open', appId: found.id };
}
