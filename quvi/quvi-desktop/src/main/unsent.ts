// Asks a console page whether it holds text not sent or saved (preload/web.ts answers for it). A page that does not answer in
// time is taken to hold some.
import { ipcMain, type WebContents } from "electron";
import { isSameOrigin } from "../core/origin";
import { WebChannel } from "../shared/web";
import { SERVER_ORIGIN } from "./config";

const ANSWER_MS = 3000;
let asked = 0;

export function unsentIn(wc: WebContents): Promise<boolean> {
  // The error page of a failed load, or the empty page before one: nothing was typed there.
  if (wc.isDestroyed() || !isSameOrigin(wc.getURL(), SERVER_ORIGIN)) return Promise.resolve(false);
  const n = ++asked;
  return new Promise((resolve) => {
    const done = (held: boolean) => {
      clearTimeout(timer);
      ipcMain.off(WebChannel.unsentAnswer, onAnswer);
      resolve(held);
    };
    const onAnswer = (e: Electron.IpcMainEvent, m: unknown, held: unknown) => {
      if (e.sender === wc && e.senderFrame?.parent === null && m === n) done(held !== false);
    };
    const timer = setTimeout(() => done(true), ANSWER_MS);
    ipcMain.on(WebChannel.unsentAnswer, onAnswer);
    wc.send(WebChannel.unsentAsk, n);
  });
}
