// The look through opened files before one leaves the PC (PCF-I6): each file's words judged, and the person asked once about
// all that were marked.
import type { About, PolicyArgs } from "../../core/pcFileArgs";
import { judge } from "../../core/pcLook";
import { Refused, type PendingCall } from "../relay/callKinds";
import type { Looked } from "../relay/pcFileCalls";
import { askAbout, type AskOptions, type LookAnswers, type LookedFile } from "./lookAsk";
import { CHANGED, type Ready } from "./pcFiles";

/** What is left of the call's time for the person to answer in; what is not looked at by then is asked as one that cannot be read. */
const ANSWER_MS = 4 * 60_000;

export async function lookThrough(c: PendingCall, files: readonly Ready[], about: About, policy: PolicyArgs, answers: LookAnswers, open: AskOptions["open"]): Promise<Looked[]> {
  const expiresAt = Date.parse(c.expiresAt);
  const until = expiresAt - ANSWER_MS;
  const looked: LookedFile[] = [];
  for (const [i, r] of files.entries()) {
    const text = await r.words(until);
    if (text.state === "changed") throw new Refused(CHANGED());
    const found = judge({ name: r.name, text, policy: policy.look });
    // Seen in the bytes of a file whose words could not be had, or hold it in another way.
    if (r.looksSecret && found.outcome !== "locked" && !found.marks.some((m) => m.kind === "key")) {
      found.marks.push({ row: 3, kind: "key", count: 1 });
      found.outcome = "ask";
    }
    looked.push({ key: String(i), path: r.path, sha256: r.sha256, folder: { id: r.grant.id, path: r.grant.place.path }, found });
  }
  const conversation = { id: String(c.conversation.id), title: c.conversation.title ?? "" };
  const out = await askAbout(looked, { conversation, server: about.server, model: about.model, answers, unreadable: policy.look.unreadable, expiresAt, open });
  return files.map((_r, i) => out.get(String(i)) ?? "left");
}
