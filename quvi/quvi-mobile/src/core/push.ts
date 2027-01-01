// Notifications through the phone (docs/spec/mobile_app.md MOB-C7): the app holds its own link to the server, and a pressed
// notification names the conversation to open.

const CONVERSATION = /^\/(session|messages)\/[A-Za-z0-9_.:-]{1,200}$/;

/**
 * A pressed notification, or null. Any app on the phone can send such a link, so it opens a conversation and nothing else. `n` tells
 * one press from another: a launch from the recent apps may deliver the same link again.
 */
export function readOpened(raw: string): { path: string; n: string } | null {
  const m = /^quring:\/\/open\/?\?([^#]*)/i.exec(raw);
  if (m === null) return null;
  const q = new URLSearchParams(m[1]);
  const path = q.get("path") ?? "";
  const n = q.get("n") ?? "";
  return CONVERSATION.test(path) && /^\d{1,20}$/.test(n) ? { path, n } : null;
}
