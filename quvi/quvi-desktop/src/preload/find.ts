// The preload of the find bar (static/find.html, a bundled local page). It gives it `window.quringFind` and nothing else; the
// main process checks that the sender is this page.
import { contextBridge, ipcRenderer } from "electron";
import { languageApi } from "./language";
import { type FindApi, FindChannel } from "../shared/find";

const api: FindApi = {
  ...languageApi,
  text: (text) => ipcRenderer.send(FindChannel.text, String(text)),
  key: (key) => ipcRenderer.send(FindChannel.key, String(key)),
  onOpen: (cb) => {
    ipcRenderer.on(FindChannel.open, (_e, text) => cb(text));
  },
  onFound: (cb) => {
    ipcRenderer.on(FindChannel.found, (_e, found) => cb(found));
  },
  onStyle: (cb) => {
    ipcRenderer.on(FindChannel.style, (_e, style) => cb(style));
  },
};
contextBridge.exposeInMainWorld("quringFind", api);
