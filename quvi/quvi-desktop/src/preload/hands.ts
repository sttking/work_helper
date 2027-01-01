// The preload of the bar that tells an agent is using this PC (static/hands.html, a bundled local page). It gives the page
// `window.quringHands` and nothing else; the main process checks that the sender is this page.
import { contextBridge, ipcRenderer } from "electron";
import { type HandsApi, HandsChannel, type HandsShown } from "../shared/hands";
import { languageApi } from "./language";

const api: HandsApi = {
  ...languageApi,
  stop: () => ipcRenderer.send(HandsChannel.stop),
  onShow: (cb) => {
    ipcRenderer.on(HandsChannel.show, (_e, s: HandsShown) => cb(s));
  },
  onStyle: (cb) => {
    ipcRenderer.on(HandsChannel.style, (_e, s) => cb(s));
  },
};
contextBridge.exposeInMainWorld("quringHands", api);
