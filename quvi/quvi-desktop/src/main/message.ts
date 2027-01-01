// A notice or a confirmation on the app's own card (static/message.html) — what an OS message box with no parent window
// was: drawn inside the main window while that window is on screen, otherwise as a window of its own that comes to the
// front (core/windowParent.ts), so one said while the app sits in the tray is not hidden behind a window the person cannot
// see. A message box with the main window as its parent stays one (it is attached to the window already).
import type { MessageInput } from "../shared/local";
import { openLocal } from "./localWindow";

export interface MessageOptions extends MessageInput {
  /** The answer when it is closed without one (Esc, ×, its window closed); default the last button. */
  cancelId?: number;
  /** The card's width; default 460. */
  width?: number;
  /** It comes up by itself while the person works, and is drawn beside the console (core/panel.ts), not over it. */
  panel?: boolean;
}

/** The index of the button pressed, or `cancelId` when it was closed without an answer. */
export async function showMessage(opts: MessageOptions): Promise<number> {
  const { cancelId, width, panel, ...input } = opts;
  const count = input.buttons?.length || 1;
  const r = await openLocal<unknown>(
    "message",
    input,
    panel ? { title: input.title, over: "panel" } : { title: input.title, width: width ?? 460, height: 440, over: "main-if-shown" },
  ).result;
  return typeof r === "number" && Number.isInteger(r) && r >= 0 && r < count ? r : (cancelId ?? count - 1);
}
