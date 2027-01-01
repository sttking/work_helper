// How a command's own end becomes the result's error (ADR 34ffam). A command that exited says so with its exit code and
// needs no error; one a signal ended is said with the signal; one whose channel closed with neither — the connection gone
// under it — is said in words, so the agent is not left with an exit code the server never sent and nothing else.
import { say } from "./i18n";

export const NO_EXIT_STATUS =
  (): string => say("exec.noExit");

/** The error a finished command's result carries, or null when it exited with a code of its own. */
export function endError(exitCode: number | null, signal: string | null): string | null {
  if (signal) return `signal ${signal}`;
  if (exitCode === null) return NO_EXIT_STATUS();
  return null;
}
