// What a PC call posts to quring — a decision, a result — sent again while quring does not take it: an agent being replaced
// answers 502 for a while, and a connection drops. Only the post is repeated, never what the call ran.

/** The waits between tries. Two minutes in all: a restart of the server takes under one. arbitrary. */
export const WAITS_MS: readonly number[] = [1_000, 2_000, 4_000, 8_000, 15_000, 15_000, 15_000, 15_000, 15_000, 15_000, 15_000];

/** Whether the same post may be taken later: `status` is quring's HTTP status, null when it did not answer. */
export function mayBeTakenLater(status: number | null): boolean {
  return status === null || status === 408 || status === 429 || status === 502 || status === 503 || status === 504;
}

export interface SendAgain {
  /** The HTTP status of a failed try, null when quring did not answer. */
  statusOf(e: unknown): number | null;
  /** Asked before every further try: true gives up with the last failure. */
  over?: () => boolean;
  waits?: readonly number[];
}

/** `send` until it is taken; throws the last failure once it can not be, or not in time. `tries` counts from 1. */
export async function sendAgain<T>(send: (tries: number) => Promise<T>, o: SendAgain): Promise<T> {
  const waits = o.waits ?? WAITS_MS;
  for (let tries = 1; ; tries++) {
    try {
      return await send(tries);
    } catch (e) {
      const wait = waits[tries - 1];
      if (wait === undefined || !mayBeTakenLater(o.statusOf(e)) || o.over?.()) throw e;
      await new Promise((r) => setTimeout(r, wait));
      if (o.over?.()) throw e;
    }
  }
}
