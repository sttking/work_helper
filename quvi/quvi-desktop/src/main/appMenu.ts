// The app's menu. Electron's own default menu stays in everything but a few rows: [새 창] (Ctrl+Shift+N, ⌘⇧N), which opens
// another console window beside the main one, [다운로드] (Ctrl+J, as in a browser), which lists what this run of the
// app downloaded, [찾기] with the next and the one before (find.ts), and [탭 닫기] (Ctrl+W, closeTab.ts), for which [창 닫기] moves to
// Ctrl+Shift+W. They are set here because the menu is the one place a shortcut reaches every
// page of the app — the console, the work space — and the menu bar itself stays hidden on Windows.
import { app, BrowserWindow, Menu, type MenuItemConstructorOptions } from "electron";
import { productName } from "../core/product";
import { pageOf } from "./frame";
import { say } from "../core/i18n";

export interface AppMenuActions {
  newWindow(): void;
  downloads(): void;
  find(): void;
  findNext(): void;
  findPrevious(): void;
  closeTab(): void;
}

// macOS names these rows after app.getName(), which stays what the app's own folder and its keychain entry are named after.
function macMenu(): MenuItemConstructorOptions {
  return {
    label: productName(),
    submenu: [
      { role: "about", label: say("menu.about") },
      { type: "separator" },
      { role: "services" },
      { type: "separator" },
      { role: "hide", label: say("menu.hide") },
      { role: "hideOthers" },
      { role: "unhide" },
      { type: "separator" },
      { role: "quit", label: say("menu.quit") },
    ],
  };
}

/** Electron's own with the find rows after it. A menu row has one key, so the second key of a find row is a hidden row's. */
function editMenu(actions: AppMenuActions, mac: boolean): MenuItemConstructorOptions {
  const next = () => actions.findNext();
  const previous = () => actions.findPrevious();
  return {
    role: "editMenu",
    label: say("menu.edit"),
    submenu: [
      { role: "undo" },
      { role: "redo" },
      { type: "separator" },
      { role: "cut" },
      { role: "copy" },
      { role: "paste" },
      ...((mac
        ? [
            { role: "pasteAndMatchStyle" },
            { role: "delete" },
            { role: "selectAll" },
            { type: "separator" },
            { label: "Speech", submenu: [{ role: "startSpeaking" }, { role: "stopSpeaking" }] },
          ]
        : [{ role: "delete" }, { type: "separator" }, { role: "selectAll" }]) satisfies MenuItemConstructorOptions[]),
      { type: "separator" },
      { label: say("menu.find"), accelerator: "CmdOrCtrl+F", click: () => actions.find() },
      { label: say("menu.findNext"), accelerator: mac ? "Command+G" : "F3", click: next },
      { label: say("menu.findPrevious"), accelerator: mac ? "Shift+Command+G" : "Shift+F3", click: previous },
      { label: say("menu.findNext"), accelerator: mac ? "F3" : "Ctrl+G", visible: false, click: next },
      { label: say("menu.findPrevious"), accelerator: mac ? "Shift+F3" : "Ctrl+Shift+G", visible: false, click: previous },
    ],
  };
}

/** Electron's own, but for the rows that act on a window's page: that is not the window's own here (frame.ts). */
function viewMenu(): MenuItemConstructorOptions {
  const page = () => {
    const w = BrowserWindow.getFocusedWindow();
    return w && pageOf(w);
  };
  return {
    label: say("menu.view"),
    submenu: [
      { label: say("menu.reload"), accelerator: "CmdOrCtrl+R", click: () => page()?.reload() },
      { label: say("menu.hardReload"), accelerator: "Shift+CmdOrCtrl+R", click: () => page()?.reloadIgnoringCache() },
      { label: say("menu.devTools"), accelerator: process.platform === "darwin" ? "Alt+Command+I" : "Ctrl+Shift+I", click: () => page()?.toggleDevTools() },
      { type: "separator" },
      { role: "resetZoom", label: say("menu.actualSize") },
      { role: "zoomIn", label: say("menu.zoomIn") },
      { role: "zoomOut", label: say("menu.zoomOut") },
      { type: "separator" },
      { role: "togglefullscreen", label: say("menu.fullScreen") },
    ],
  };
}

/** Electron's own. Off macOS that has a second [close] row, whose Ctrl+W would take the key from [탭 닫기]: the file menu's is enough. */
function windowMenu(mac: boolean): MenuItemConstructorOptions {
  return { role: "windowMenu", label: say("menu.window"), ...(mac ? {} : { submenu: [{ role: "minimize" }, { role: "zoom" }] }) };
}

/** Installed again when the product's name changes. */
export function installAppMenu(actions: AppMenuActions): void {
  const mac = process.platform === "darwin";
  if (mac) app.setAboutPanelOptions({ applicationName: productName() });
  const template: MenuItemConstructorOptions[] = [
    ...(mac ? [macMenu()] : []),
    {
      label: say("common.file"),
      submenu: [
        { label: say("menu.newWindow"), accelerator: "CmdOrCtrl+Shift+N", click: () => actions.newWindow() },
        { label: say("common.downloads"), accelerator: "CmdOrCtrl+J", click: () => actions.downloads() },
        { type: "separator" },
        { label: say("menu.closeTab"), accelerator: "CmdOrCtrl+W", click: () => actions.closeTab() },
        { role: "close", label: say("menu.closeWindow"), accelerator: "CmdOrCtrl+Shift+W" },
      ],
    },
    editMenu(actions, mac),
    viewMenu(),
    windowMenu(mac),
  ];
  Menu.setApplicationMenu(Menu.buildFromTemplate(template));
}
