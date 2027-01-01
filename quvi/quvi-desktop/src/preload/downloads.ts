// The preload of the download panel (static/downloads.html, a bundled local page the app draws over the bottom-right of the
// main window). It gives the panel `window.quringDownloads` and nothing else; the main process checks that the sender is
// this page.
import { contextBridge, ipcRenderer } from "electron";
import { languageApi } from "./language";
import { DownloadsChannel, type DownloadsApi, type DownloadsState } from "../shared/downloads";

const api: DownloadsApi = {
  ...languageApi,
  act: (id, action) => ipcRenderer.send(DownloadsChannel.act, id | 0, String(action)),
  panel: (action) => ipcRenderer.send(DownloadsChannel.panel, String(action)),
  size: (w, h) => ipcRenderer.send(DownloadsChannel.size, Number(w), Number(h)),
  hover: (over) => ipcRenderer.send(DownloadsChannel.hover, !!over),
  onState: (cb) => {
    ipcRenderer.on(DownloadsChannel.state, (_e, s: DownloadsState) => cb(s));
  },
  onStyle: (cb) => {
    ipcRenderer.on(DownloadsChannel.style, (_e, s) => cb(s));
  },
};
contextBridge.exposeInMainWorld("quringDownloads", api);
