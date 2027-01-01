// How a save, and the undo of one, lands on a file the person may have open or may have changed meanwhile. Pure.
import { win32 } from "node:path";

/** How long a save waits for the person's program to let the file go. */
export const WAIT_FOR_PROGRAM_MS = 10 * 60_000;

export type SaveStep =
  | { do: "replace" }
  /** The person's program holds the file: tried again when it lets go. */
  | { do: "wait" }
  /** The person changed it since it was read: the agent reads it again and makes its change on that. */
  | { do: "read-again" }
  /** The new content goes beside the file, which stays as it is. */
  | { do: "beside" };

export function saveStep(s: {
  heldByProgram: boolean;
  waitedMs: number;
  /** The content's fingerprint when it was read for this change, and now. */
  readAs: string;
  standsAs: string;
  /** The agent read it again and found that the person changed the same part. */
  samePart?: boolean;
}): SaveStep {
  if (s.heldByProgram) return s.waitedMs < WAIT_FOR_PROGRAM_MS ? { do: "wait" } : { do: "beside" };
  if (s.samePart) return { do: "beside" };
  return s.readAs === s.standsAs ? { do: "replace" } : { do: "read-again" };
}

/** A free name beside `file`: `보고서 (수정본).xlsx`, then `보고서 (수정본 2).xlsx`. `taken` compares as Windows does. */
export function besideName(file: string, word: string, taken: (path: string) => boolean): string {
  const { dir, name, ext } = win32.parse(file);
  for (let n = 1; ; n++) {
    const at = win32.join(dir, `${name} (${word}${n === 1 ? "" : ` ${n}`})${ext}`);
    if (!taken(at)) return at;
  }
}
