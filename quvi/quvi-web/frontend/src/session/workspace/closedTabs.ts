import type { CanvasTab } from '../canvas/tabs';
import type { Tab } from './db-sql-tabs';

/** A tab the person closed, or the agent at their word, and where it stood. `withPanel`: the panel went with it, as with its last tab. */
export type ClosedTab = ({ canvas: CanvasTab; sql?: undefined } | { sql: Tab; canvas?: undefined }) & { at: number; withPanel: boolean };

// As many as Chrome keeps. An SQL tab holds its rows.
const MAX_CLOSED = 25;

/** What Ctrl+Shift+T opens again, the last closed at the end. Of the conversation on the screen only, and gone with it. */
export const ClosedTabs = {
  all: [] as ClosedTab[],
  put(tab: ClosedTab): void {
    this.all = [...this.all, tab].slice(-MAX_CLOSED);
  },
  clear(): void {
    this.all = [];
  },
};
