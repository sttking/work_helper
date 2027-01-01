// The text not sent in the console pages, over the app's restart into a new version: asked of each page just before (preload/web.ts
// answers for it), kept in the encrypted file of restartKeep.ts, and taken back once by the page that opens in its window.
import { ipcMain, type WebContents } from "electron";
import { type Drafts, parseDrafts } from "../core/drafts";
import { isSameOrigin } from "../core/origin";
import { WebChannel } from "../shared/web";
import { SERVER_ORIGIN } from "./config";

/** The person pressed and waits; a page that hangs has nothing to give. */
const ANSWER_MS = 2000;
let asked = 0;

/** Empty for a console from before this, which does not answer with any. */
export function draftsIn(wc: WebContents): Promise<Drafts> {
  if (wc.isDestroyed() || !isSameOrigin(wc.getURL(), SERVER_ORIGIN)) return Promise.resolve({});
  const n = ++asked;
  return new Promise((resolve) => {
    const done = (d: Drafts) => {
      clearTimeout(timer);
      ipcMain.off(WebChannel.draftsAnswer, onAnswer);
      resolve(d);
    };
    const onAnswer = (e: Electron.IpcMainEvent, m: unknown, drafts: unknown) => {
      if (e.sender === wc && e.senderFrame?.parent === null && m === n) done(parseDrafts(drafts));
    };
    const timer = setTimeout(() => done({}), ANSWER_MS);
    ipcMain.on(WebChannel.draftsAnswer, onAnswer);
    wc.send(WebChannel.draftsAsk, n);
  });
}

/** What waits for its page after the restart. */
export class KeptDrafts {
  private readonly waiting = new Map<WebContents, Drafts>();

  put(wc: WebContents, d: Drafts): void {
    if (Object.keys(d).length === 0) return;
    this.waiting.set(wc, d);
    wc.once("destroyed", () => this.waiting.delete(wc));
  }

  /** Once: a page loaded again must not bring back what was sent since. */
  take(wc: WebContents): Drafts {
    const d = this.waiting.get(wc) ?? {};
    this.waiting.delete(wc);
    return d;
  }

  /** Somebody signed in anew: it may be another person. */
  clear(): void {
    this.waiting.clear();
  }
}
