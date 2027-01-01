// The [업데이트] of a window's title bar (renderer/titlebar.ts), in words. It stands only while a version is received; while one
// is on its way for the first time nothing is said.
import { say } from "./i18n";

export interface UpdateButton {
  /** The version a press goes into. */
  version: string;
  /** What it brings for the person, newest first; may be empty. */
  changes: readonly string[];
  /** `coming`: pressed while a newer version was still on its way, which the restart waits for. */
  phase: "ready" | "coming" | "restarting";
}

/** A tooltip is read at a glance; the desktop app screen shows the rest after the update. */
const TELL_AT_MOST = 2;

const LABEL = { get ready() { return say("update.update"); }, get coming() { return say("update.receiving"); }, get restarting() { return say("update.restarting"); } } as const;

export function updateLabel(b: UpdateButton): string {
  return LABEL[b.phase];
}

/** The tooltip, and what a screen reader says after the label. */
export function updateTip(b: UpdateButton): string {
  const does = {
    ready: say("update.pressHint"),
    coming: say("update.receivingHint"),
    restarting: say("update.restartingHint"),
  }[b.phase];
  return [say("update.newVersion", { version: b.version }), ...b.changes.slice(0, TELL_AT_MOST).map((c) => `· ${c}`), does].join("\n");
}
