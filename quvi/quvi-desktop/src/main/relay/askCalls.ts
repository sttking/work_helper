// The link's part for the voice in a browser's tab, which cannot see this app's windows: the server passes on what that tab asks (`asks`),
// and the app answers as it does for its own page (main/localWindow.ts). The names and paths of this PC go this way only where the server
// says that the deployment lets them.
import type { AsksMsg, AsksToldMsg } from "@contracts/relay";
import type { NativeAskRead, NativeAskWindow } from "@contracts/native";
import { besideTold, upToMost } from "../../core/askWindow";
import type { LinkExtension } from "./link";

export interface AskWindows {
  read(id?: number): Promise<NativeAskWindow[]>;
  readForAgent(): Promise<NativeAskRead[]>;
  mark(id: unknown, button: unknown): Promise<string>;
  write(id: unknown, text: unknown): Promise<string>;
}

export function askCalls(windows: AskWindows): LinkExtension {
  const answer = async (m: Partial<AsksMsg>): Promise<Omit<AsksToldMsg, "type" | "id">> => {
    if (m.what === "read" && m.agent === true) return { windows: upToMost(await windows.readForAgent()), withoutPcNames: true };
    if (m.what === "read" && m.names === true) return { windows: upToMost(await windows.read(typeof m.window === "number" ? m.window : undefined)) };
    if (m.what === "read") return { windows: besideTold(await windows.read()) };
    if (m.what === "mark") return { did: await windows.mark(m.window, m.button) };
    if (m.what === "write") return { did: await windows.write(m.window, m.text) };
    return {};
  };
  return {
    onMessage(raw, link) {
      if (raw.type !== "asks" || typeof raw["id"] !== "string") return false;
      const id = raw["id"];
      void answer(raw as Partial<AsksMsg>).catch(() => ({})).then((told) => link.send({ type: "asks_told", id, ...told }));
      return true;
    },
  };
}
