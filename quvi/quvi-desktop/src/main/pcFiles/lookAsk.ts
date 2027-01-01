// The one question about the files the look marked (PCF-I6): what is asked in the window, and the answers kept, by the
// conversation and the file as it is. Leaving out is the answer of a window that is closed.
import { win32 } from "node:path";
import type { Found, LookPolicy, Mark, MarkKind } from "../../core/pcLook";
import { visible } from "../../core/visible";
import type { PcLookInput, PcLookOutput } from "../../shared/local";
import type { LocalWindowHandle, LocalWindowOptions } from "../localWindow";
import { say } from "../../core/i18n";

export type Answer = "read" | "left";

export interface LookedFile {
  /** The caller's own word for it, as the path or the `ref` it was sent. */
  key: string;
  /** Its real place. */
  path: string;
  sha256: string;
  /** The grant it was opened by: unreadable files are asked for once for each. */
  folder: { id: string; path: string };
  found: Found;
}

export interface AskOptions {
  conversation: { id: string; title: string };
  server: string;
  model: string;
  answers: LookAnswers;
  unreadable: LookPolicy["unreadable"];
  /** The call's own end: the window closes with it, and that is no answer of the person's. */
  expiresAt: number;
  open(input: PcLookInput, opts: LocalWindowOptions): LocalWindowHandle<PcLookOutput>;
}

/** The person's answers, for as long as the app runs. */
export class LookAnswers {
  private readonly files = new Map<string, Map<string, Answer>>();
  private readonly folders = new Map<string, Map<string, Answer>>();
  private readonly asking = new Map<string, Promise<unknown>>();

  /** Null: to be asked. A file with a mark is not let through by an answer about unreadable ones. */
  of(conversation: string, f: LookedFile): Answer | null {
    const own = this.files.get(conversation)?.get(f.sha256);
    if (own) return own;
    return f.found.outcome === "unreadable" ? (this.folders.get(conversation)?.get(f.folder.id) ?? null) : null;
  }

  file(conversation: string, sha256: string, answer: Answer): void {
    this.put(this.files, conversation, sha256, answer);
  }

  folder(conversation: string, id: string, answer: Answer): void {
    this.put(this.folders, conversation, id, answer);
  }

  /** Of one conversation (it was deleted), or of all (signed out). */
  forget(conversation?: string): void {
    for (const m of [this.files, this.folders]) {
      if (conversation === undefined) m.clear();
      else m.delete(conversation);
    }
  }

  /** One question at a time in a conversation: the second may be answered by the first. */
  async inTurn<T>(conversation: string, ask: () => Promise<T>): Promise<T> {
    const before = this.asking.get(conversation) ?? Promise.resolve();
    const mine = before.catch(() => undefined).then(ask);
    this.asking.set(conversation, mine);
    try {
      return await mine;
    } finally {
      if (this.asking.get(conversation) === mine) this.asking.delete(conversation);
    }
  }

  private put(into: Map<string, Map<string, Answer>>, conversation: string, key: string, answer: Answer): void {
    const m = into.get(conversation) ?? new Map<string, Answer>();
    into.set(conversation, m.set(key, answer));
  }
}

export const WHY: Record<MarkKind, (n: number) => string> = {
  "secret-name": () => say("look.secretName"),
  name: () => say("look.sensitiveName"),
  key: () => say("look.key"),
  label: () => say("look.label"),
  confidential: () => say("look.marking"),
  resident: (n) => say("look.residentNumber", { n }),
  card: (n) => say("look.cardNumber", { n }),
  account: (n) => say("look.accountNumber", { n }),
  form: (n) => say("look.companyNumber", { n }),
};

export const why = (marks: readonly Mark[]): string[] => marks.map((m) => WHY[m.kind](m.count));

/** What becomes of each file, by its `key`; the person is asked only for those without an answer yet. */
export function askAbout(files: readonly LookedFile[], o: AskOptions): Promise<Map<string, Answer | "locked">> {
  return o.answers.inTurn(o.conversation.id, async () => {
    const out = new Map<string, Answer | "locked">();
    const ask: LookedFile[] = [];
    for (const f of files) {
      const { outcome } = f.found;
      const known = outcome === "locked" ? "locked" : outcome === "clean" || (outcome === "unreadable" && o.unreadable === "run") ? "read" : o.answers.of(o.conversation.id, f);
      if (known) out.set(f.key, known);
      else ask.push(f);
    }
    if (ask.length === 0) return out;

    // The same content under two names is one question of each name, and either refusal leaves both out.
    const marked = ask.filter((f) => f.found.outcome === "ask");
    const groups = new Map<string, LookedFile[]>();
    for (const f of ask) if (f.found.outcome === "unreadable") groups.set(f.folder.id, [...(groups.get(f.folder.id) ?? []), f]);

    const h = o.open(
      {
        conversation: visible(o.conversation.title),
        server: visible(o.server),
        model: visible(o.model),
        marked: marked.map((f) => ({ key: f.key, name: visible(win32.basename(f.path)), folder: visible(win32.dirname(f.path)), why: why(f.found.marks) })),
        unreadable: [...groups].map(([folder, g]) => ({ folder, path: visible(g[0]!.folder.path), names: g.map((f) => visible(win32.basename(f.path))) })),
      },
      { title: say("look.title"), over: "panel" },
    );
    let expired = false;
    const expiry = setTimeout(() => {
      expired = true;
      h.close();
    }, Math.max(0, o.expiresAt - Date.now()));
    const said = await h.result;
    clearTimeout(expiry);

    const keys = new Set(said?.files);
    const folders = new Set(said?.folders);
    const left = new Set(marked.filter((f) => !keys.has(f.key)).map((f) => f.sha256));
    for (const f of marked) {
      const answer = left.has(f.sha256) ? "left" : "read";
      out.set(f.key, answer);
      if (!expired) o.answers.file(o.conversation.id, f.sha256, answer);
    }
    for (const [id, g] of groups) {
      const answer = folders.has(id) ? "read" : "left";
      for (const f of g) {
        out.set(f.key, answer);
        if (!expired) o.answers.file(o.conversation.id, f.sha256, answer);
      }
      if (!expired) o.answers.folder(o.conversation.id, id, answer);
    }
    return out;
  });
}
