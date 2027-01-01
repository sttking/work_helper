// The preload of the app's own local windows (bundled HTML under dist/static, never remote content).
import type { PageAsk } from "../core/askWindow";
import { contextBridge, ipcRenderer } from "electron";
import { type LocalApi, LocalChannel, type PanelShown } from "../shared/local";

const api: LocalApi = {
  input: () => ipcRenderer.invoke(LocalChannel.input),
  submit: (value) => ipcRenderer.send(LocalChannel.submit, value),
  action: (name) => ipcRenderer.send(LocalChannel.action, String(name)),
  request: (name, payload) => ipcRenderer.invoke(LocalChannel.request, String(name), payload),
  height: (px) => ipcRenderer.send(LocalChannel.height, px),
  onShown: (cb) => void ipcRenderer.on(LocalChannel.shown, (_e, s: PanelShown) => cb(s)),
  onEye: (answer) => void ipcRenderer.on(LocalChannel.eye, (_e, n: number, ask: PageAsk) => ipcRenderer.send(LocalChannel.eyeTold, n, answer(ask))),
};
contextBridge.exposeInMainWorld("quringLocal", api);
