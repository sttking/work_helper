// The words the person types when refusing a call travel to the conversation's agent; they are bounded here.

/** The most characters of a refusal reason the app sends (the server keeps at most this many). */
export const REASON_MAX = 500;

/** What the person typed, trimmed and cut at {@link REASON_MAX} without splitting a surrogate pair; undefined when empty. */
export function clampReason(reason: string | undefined | null): string | undefined {
  const r = reason?.trim() ?? "";
  if (r === "") return undefined;
  if (r.length <= REASON_MAX) return r;
  let cut = REASON_MAX - 1;
  const code = r.charCodeAt(cut - 1);
  if (code >= 0xd800 && code <= 0xdbff) cut--;
  return r.slice(0, cut) + "…";
}
