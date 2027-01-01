import type { StreamEvent } from './types';

/** For tests: what the server sends on attaching — the events so far, then the one `session.updated` that ends the replay. */
export function replayed(events: StreamEvent[]): StreamEvent[] {
  // Between two whole numbers, so a test's own numbering goes on from its last event.
  return [...events, { seq: (events[events.length - 1]?.seq ?? 0) + 0.5, type: 'session.updated' } as StreamEvent];
}
