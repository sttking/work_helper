// The preload of 서버's work space (static/workspace.html, a bundled local page shown inside the main window). It gives the
// page `window.quringWorkspace` and nothing else; every call names one of the space's own tabs, and the main process checks
// that the sender is this page.
import { contextBridge, ipcRenderer, webUtils } from "electron";
import { languageApi } from "./language";
import { type WorkspaceApi, type WsEvent, WorkspaceChannel } from "../shared/workspace";

const api: WorkspaceApi = {
  ...languageApi,
  hosts: () => ipcRenderer.invoke(WorkspaceChannel.hosts),
  open: (host, cols, rows) => ipcRenderer.invoke(WorkspaceChannel.open, String(host), cols | 0, rows | 0),
  split: (sid, cols, rows) => ipcRenderer.invoke(WorkspaceChannel.split, sid | 0, cols | 0, rows | 0),
  reconnect: (sid, cols, rows) => ipcRenderer.invoke(WorkspaceChannel.reconnect, sid | 0, cols | 0, rows | 0),
  close: (sid) => ipcRenderer.send(WorkspaceChannel.close, sid | 0),
  input: (sid, data) => ipcRenderer.send(WorkspaceChannel.input, sid | 0, String(data)),
  resize: (sid, cols, rows) => ipcRenderer.send(WorkspaceChannel.resize, sid | 0, cols | 0, rows | 0),
  files: (sid, req) => ipcRenderer.invoke(WorkspaceChannel.files, sid | 0, req),
  cwd: (sid) => ipcRenderer.invoke(WorkspaceChannel.cwd, sid | 0),
  forward: (sid, req) => ipcRenderer.invoke(WorkspaceChannel.forward, sid | 0, req),
  transfer: (id, action) => ipcRenderer.send(WorkspaceChannel.transfer, id | 0, String(action)),
  pathsOf: (files) => [...files].map((f) => webUtils.getPathForFile(f)).filter((p) => p !== ""),
  clipboard: {
    read: () => ipcRenderer.invoke(WorkspaceChannel.clipboardRead),
    write: (text) => ipcRenderer.send(WorkspaceChannel.clipboardWrite, String(text)),
  },
  onEvent: (cb) => {
    ipcRenderer.on(WorkspaceChannel.event, (_e, ev: WsEvent) => cb(ev));
  },
};
contextBridge.exposeInMainWorld("quringWorkspace", api);
