// Speaking into another window: what a press of its key does, and what the small window says when the text could not be put there.
import type { Phase } from "./voiceKey";

export type Dictating = "off" | "listening" | "writing";

/** A tap begins and the next one ends; held down, it lasts as long as the key. */
export class DictateKey {
  private began = false;

  constructor(private readonly state: () => Dictating, private readonly act: (what: "start" | "finish") => void) {}

  feed(phase: Phase): void {
    if (phase === "down") {
      this.began = this.state() === "off";
      if (this.began) this.act("start");
      else if (this.state() === "listening") this.act("finish");
    } else if (phase === "up") {
      if (this.began && this.held && this.state() === "listening") this.act("finish");
      this.began = false;
    }
    this.held = phase === "held";
  }

  private held = false;
}

/** What `quring-type where` answers; null for anything else. */
export interface Front {
  window: string;
  process: number;
  above: boolean;
}

export function parseFront(line: string): Front | null {
  try {
    const f = JSON.parse(line) as Partial<Front> | null;
    return typeof f?.window === "string" && /^\d+-\d+$/.test(f.window) && typeof f.process === "number" && f.process > 0 && typeof f.above === "boolean"
      ? { window: f.window, process: f.process, above: f.above }
      : null;
  } catch {
    return null;
  }
}

export type NotTyped = "moved" | "above" | "keys" | "failed";
export type Typed = { typed: true } | { typed: false; why: NotTyped; some: boolean };

export function parseTyped(line: string): Typed {
  try {
    const t = JSON.parse(line) as { typed?: unknown; why?: unknown; some?: unknown } | null;
    if (t?.typed === true) return { typed: true };
    if (t?.why === "moved" || t?.why === "above" || t?.why === "keys") return { typed: false, why: t.why, some: t.some === true };
    // A helper that broke off may have typed some of it.
    return { typed: false, why: "failed", some: t?.some !== false };
  } catch {
    return { typed: false, why: "failed", some: true };
  }
}
