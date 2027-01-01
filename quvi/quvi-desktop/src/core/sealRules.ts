// What the sealing window may take (ADR cymb1p) — pure, so the window's page can use it without the crypto (core/seal.ts).
import { say } from "./i18n";

/** A value's most characters — a bound on memory and on the window, not a policy (the same as a secret slot's). */
export const SEAL_VALUE_MAX = 8192;

/** Why a value cannot be sealed, in the person's words — null when it can. Never says the value. */
export function sealValueRefusal(value: unknown): string | null {
  if (typeof value !== "string" || value === "") return say("secret.empty");
  if (/[\n\r\u0000]/.test(value)) return say("secret.lineBreak");
  if (value.length > SEAL_VALUE_MAX) return say("secret.tooLong", { max: SEAL_VALUE_MAX });
  return null;
}
