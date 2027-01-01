// The preload of a window's title bar (static/titlebar.html, a bundled local page). It gives it `window.quringTitleBar` and
// nothing else.
import { contextBridge, ipcRenderer } from "electron";
import { languageApi } from "./language";
import { type TitleBarApi, TitleBarChannel, type TitleBarState } from "../shared/titlebar";

const api: TitleBarApi = {
  ...languageApi,
  ground: (colour) => ipcRenderer.send(TitleBarChannel.ground, String(colour)),
  twice: () => ipcRenderer.send(TitleBarChannel.twice),
  update: () => ipcRenderer.send(TitleBarChannel.update),
  leave: () => ipcRenderer.send(TitleBarChannel.leave),
  onToUpdate: (cb) => {
    ipcRenderer.on(TitleBarChannel.toUpdate, () => cb());
  },
  onState: (cb) => {
    ipcRenderer.on(TitleBarChannel.state, (_e, s: TitleBarState) => cb(s));
  },
};
contextBridge.exposeInMainWorld("quringTitleBar", api);
