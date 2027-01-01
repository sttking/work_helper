// The preload of the voice's small window (static/voice.html, a bundled local page). It gives the page `window.quringVoice` and
// nothing else; the main process checks that the sender is this page.
import { contextBridge, ipcRenderer } from "electron";
import { languageApi } from "./language";
import { type VoiceApi, VoiceChannel, type VoiceDrawn } from "../shared/voice";

const api: VoiceApi = {
  ...languageApi,
  press: (what) => ipcRenderer.send(VoiceChannel.press, what),
  onState: (cb) => {
    ipcRenderer.on(VoiceChannel.state, (_e, s: VoiceDrawn) => cb(s));
  },
  onLevel: (cb) => {
    ipcRenderer.on(VoiceChannel.level, (_e, level: number) => cb(level));
  },
  onStyle: (cb) => {
    ipcRenderer.on(VoiceChannel.style, (_e, s) => cb(s));
  },
};
contextBridge.exposeInMainWorld("quringVoice", api);
