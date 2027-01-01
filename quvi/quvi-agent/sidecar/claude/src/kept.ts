// What the session said and no agent has confirmed yet. An agent that writes a turn down says up to where it did, so another
// one can go on after that point: nothing is missing between the two and nothing stands twice.

import type { Conn } from './session.js';
import type { JsonObject } from './wire.js';

/** The most events kept. arbitrary. */
export const KEPT_MAX_EVENTS = 20_000;

/** The most characters of events kept: one event can be a whole file. arbitrary. */
export const KEPT_MAX_CHARS = 32_000_000;

interface Kept {
  seq: number;
  event: JsonObject;
  chars: number;
  /** It was written to a connection. That alone does not say that the agent wrote it down. */
  told: boolean;
}

/** How an attached agent reads. One that does not number confirms nothing, so nothing told to it is kept. */
export interface Reader {
  conn: Conn;
  numbered: boolean;
}

const deltaOf = (e: JsonObject) => (e.type === 'item.delta' ? `${e.turnId}/${e.itemId}` : null);

function completedItemOf(e: JsonObject): string | null {
  if (e.type !== 'item.completed') return null;
  return `${e.turnId}/${(e.item as JsonObject).id}`;
}

export function keptEvents(maxEvents = KEPT_MAX_EVENTS, maxChars = KEPT_MAX_CHARS) {
  let list: Kept[] = [];
  let chars = 0;
  let last = 0;
  /** The newest event that was dropped with nobody having confirmed it. */
  let lostTo = 0;
  /** The newest event told to an agent that does not number. An agent that numbers cannot know whether that one wrote it. */
  let unnumberedTo = 0;

  function keepOnly(stays: (k: Kept) => boolean): void {
    list = list.filter(stays);
    chars = list.reduce((sum, k) => sum + k.chars, 0);
  }

  function shrink(): void {
    if (list.length <= maxEvents && chars <= maxChars) return;
    // The pieces of a text that stands whole further on say nothing of their own: dropping them loses nothing.
    const whole = new Set(list.map((k) => completedItemOf(k.event)).filter((id) => id != null));
    keepOnly((k) => {
      const piece = deltaOf(k.event);
      return piece == null || !whole.has(piece);
    });
    // Down to nine tenths, so that a full store is not gone through again at every event.
    if (list.length <= maxEvents && chars <= maxChars) return;
    let drop = 0;
    while (drop < list.length && (list.length - drop > maxEvents * 0.9 || chars > maxChars * 0.9)) {
      chars -= list[drop].chars;
      lostTo = list[drop].seq;
      drop += 1;
    }
    list = list.slice(drop);
  }

  return {
    /** An event of the session, told to the agent that is attached. */
    add(event: JsonObject, reader: Reader | null): void {
      last += 1;
      if (reader != null && !reader.numbered) {
        unnumberedTo = last;
        reader.conn.write(event);
        return;
      }
      const size = JSON.stringify(event).length;
      list.push({ seq: last, event, chars: size, told: reader != null });
      chars += size;
      reader?.conn.write({ ...event, seq: last });
      shrink();
    },

    /** The attached agent wrote down everything up to `seq`. */
    confirm(seq: number): void {
      if (list.length > 0 && list[0].seq <= seq) keepOnly((k) => k.seq > seq);
    },

    /** Drops everything, and nobody is told that it is missing. The numbers go on. */
    forget(): void {
      list = [];
      chars = 0;
      lostTo = 0;
      unnumberedTo = 0;
    },

    /**
     * Hands a newly attached agent what it has not got.
     *
     * @param after the last event a numbered agent wrote down; null when it names none of this process
     */
    handTo(reader: Reader, after: number | null): void {
      if (!reader.numbered) {
        // Told events may stand in the record already, and this agent could not tell.
        const untold = list.filter((k) => !k.told);
        list = [];
        chars = 0;
        unnumberedTo = last;
        for (const k of untold) reader.conn.write(k.event);
        return;
      }
      if (after != null) this.confirm(after);
      const missingTo = after == null ? lostTo : Math.max(lostTo, unnumberedTo);
      if (missingTo > (after ?? 0)) reader.conn.write({ type: 'gap', from: (after ?? 0) + 1, to: missingTo });
      for (const k of list) {
        k.told = true;
        reader.conn.write({ ...k.event, seq: k.seq });
      }
    },

    get last(): number {
      return last;
    },
  };
}
