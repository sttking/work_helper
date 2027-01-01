// Ctrl+W (⌘W): the tab the person looks at in the Canvas, not the window. Only the console knows its tabs, so it is told of the
// key and says whether it took it (preload/web.ts). The key is the menu's (appMenu.ts), which comes after the page's own: a
// terminal of 서버 keeps Ctrl+W for its shell.
import { type BrowserWindow, ipcMain, type IpcMainEvent, type Session, type WebContents } from "electron";
import { isSameOrigin } from "../core/origin";
import { WebChannel } from "../shared/web";
import { SERVER_ORIGIN } from "./config";
import { pageOf } from "./frame";
import { askHasKeyboard } from "./localWindow";

const ANSWER_MS = 1000;
let asked = 0;

/**
 * @param main the main window: this key never closes it, whatever its page says — it was closed by people who meant a tab.
 * Another window goes as it always did when its page has no use for the key: one of the app's own, a console from before the key,
 * a screen without a Canvas.
 */
export async function closeTab(win: BrowserWindow | null, main: BrowserWindow, ses: Session): Promise<void> {
  if (!win || win.isDestroyed() || askHasKeyboard(win)) return;
  const page = pageOf(win);
  const console = page.session === ses && isSameOrigin(page.getURL(), SERVER_ORIGIN);
  if (console && (await taken(page))) return;
  if (win !== main && !win.isDestroyed()) win.close();
}

/** A page that does not answer in time is taken to have taken it: what it holds is not known, and 창 닫기 is still there. */
function taken(page: WebContents): Promise<boolean> {
  const n = ++asked;
  return new Promise((resolve) => {
    const done = (took: boolean) => {
      clearTimeout(timer);
      ipcMain.off(WebChannel.closeTabAnswer, heard);
      resolve(took);
    };
    const heard = (e: IpcMainEvent, m: unknown, took: unknown) => {
      if (e.sender === page && e.senderFrame?.parent === null && m === n) done(took === true);
    };
    const timer = setTimeout(() => done(true), ANSWER_MS);
    ipcMain.on(WebChannel.closeTabAnswer, heard);
    page.send(WebChannel.closeTabAsk, n);
  });
}
