// The preload of the camera's small window (main/pcUse/camera.ts).
import { contextBridge, ipcRenderer } from "electron";
import { type CameraApi, CameraChannel } from "../shared/camera";

const api: CameraApi = {
  job: () => ipcRenderer.invoke(CameraChannel.job),
  turn: (label, times) => ipcRenderer.invoke(CameraChannel.turn, label, times),
  done: (result) => ipcRenderer.send(CameraChannel.done, result),
  stop: () => ipcRenderer.send(CameraChannel.stop),
};
contextBridge.exposeInMainWorld("quringCamera", api);
