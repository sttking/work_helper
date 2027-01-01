// Native notifications the console asks for through `quringNative.notify` — instead of the service worker's (ADR 0165).
// A click brings the window forward on the notification's address; only addresses on the server are followed.
import { Notification } from "electron";
import type { NativeNotice } from "@contracts/native";
import { resolveSameOrigin } from "../core/origin";
import { productName } from "../core/product";
import { appIcon } from "./branding";
import { SERVER_ORIGIN } from "./config";
import type { MainWindow } from "./window";

export class Notifier {
  // Shown notifications are kept referenced: a collected one loses its click handler (Windows).
  private readonly shown = new Map<string, Notification>();
  private seq = 0;

  constructor(private readonly window: MainWindow) {}

  notify(n: NativeNotice): void {
    if (!Notification.isSupported()) return;
    const url = resolveSameOrigin(n.url, SERVER_ORIGIN) ?? SERVER_ORIGIN + "/";
    const key = n.tag ?? `#${++this.seq}`;
    this.shown.get(key)?.close();
    const note = new Notification({
      title: n.title || productName(),
      body: n.body,
      icon: appIcon(),
    });
    note.on("click", () => this.window.showAt(url));
    note.on("close", () => {
      if (this.shown.get(key) === note) this.shown.delete(key);
    });
    this.shown.set(key, note);
    note.show();
  }
}
