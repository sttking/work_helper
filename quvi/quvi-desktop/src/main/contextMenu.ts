import { BrowserWindow, Menu, type WebContents } from "electron";
import { type EditRole, menuFor } from "../core/contextMenu";
import { say } from "../core/i18n";

const LABELS: Record<EditRole, string> = { get cut() { return say("menu.cut"); }, get copy() { return say("common.copy"); }, get paste() { return say("menu.paste"); }, get selectAll() { return say("menu.selectAll"); } };

/** The right-click menu of a page. A page that draws a menu of its own there keeps it: Electron says nothing then. */
export function offerEditMenu(contents: WebContents): void {
  contents.on("context-menu", (_e, params) => {
    const items = menuFor(params);
    const window = BrowserWindow.fromWebContents(contents);
    if (items.length === 0 || !window) return;
    Menu.buildFromTemplate(items.map(({ role, enabled }) => ({ role, enabled, label: LABELS[role] }))).popup({ window });
  });
}
