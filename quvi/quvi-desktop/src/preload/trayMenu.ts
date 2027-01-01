// The preload of the tray's menu (static/tray-menu.html, a bundled local page). It gives the page `window.quringTrayMenu` and
// nothing else; the main process checks that the sender is this page.
import { contextBridge, ipcRenderer } from "electron";
import { languageApi } from "./language";
import { type TrayMenuApi, TrayMenuChannel, type TrayMenuShown } from "../shared/trayMenu";

const api: TrayMenuApi = {
  ...languageApi,
  drawn: (seq) => ipcRenderer.send(TrayMenuChannel.drawn, Number(seq)),
  choose: (id) => ipcRenderer.send(TrayMenuChannel.choose, Number(id)),
  leave: (byKey) => ipcRenderer.send(TrayMenuChannel.leave, byKey === true),
  onShow: (cb) => {
    ipcRenderer.on(TrayMenuChannel.show, (_e, s: TrayMenuShown | null) => cb(s));
  },
  onStyle: (cb) => {
    ipcRenderer.on(TrayMenuChannel.style, (_e, s) => cb(s));
  },
};
contextBridge.exposeInMainWorld("quringTrayMenu", api);
