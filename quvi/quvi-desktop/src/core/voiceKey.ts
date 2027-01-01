// The voice's key: how it is written, when it is down, and when it was let go. In the app's own window the system tells of both. In
// another window it only tells of the press - on Windows again and again while the key is down, which is how letting go is known, and
// on macOS once, where the key's own Ctrl, Alt, Shift and Meta are watched from then on.

export type Phase = "down" | "held" | "up";

/** Down so long is a hold, not a tap; quring-web's `voice/press.ts` has the same. */
export const HELD_MS = 350;
/** Windows repeats a key first after a quarter of a second to a second, as the person set it. */
const FIRST_REPEAT_MS = 1_100;
/** Its slowest repeat comes every 400 ms. */
const SLOWEST_REPEAT_MS = 500;
const FASTEST_END_MS = 120;
/** The watch of the modifiers has said nothing for so long: it will not. */
const UNWATCHED_MS = 2_000;

export interface VoiceKey {
  /** As Electron's `globalShortcut` takes it. */
  accelerator: string;
  ctrl: boolean;
  alt: boolean;
  shift: boolean;
  meta: boolean;
  /** `KeyboardEvent.code`. */
  code: string;
}

const KEY = /^(?:Space|[A-Z]|[0-9]|F(?:[1-9]|1[0-2]))$/;
const MODIFIERS = { Ctrl: "Control", Alt: "Alt", Shift: "Shift", Meta: "Super" } as const;

/** `Ctrl+Shift+Space`, or null for what is no key a person can keep: a letter alone would be taken from every program. */
export function parseVoiceKey(text: string): VoiceKey | null {
  const parts = text.split("+");
  const key = parts.pop() ?? "";
  const has = (m: string) => parts.includes(m);
  if (!KEY.test(key) || new Set(parts).size !== parts.length || !parts.every((m) => m in MODIFIERS)) return null;
  if (!has("Ctrl") && !has("Alt") && !has("Meta") && !key.startsWith("F")) return null;
  // Alone it goes to the panel that asks and back (core/panel.ts).
  if (text === "F6") return null;
  return {
    accelerator: [...parts.map((m) => MODIFIERS[m as keyof typeof MODIFIERS]), key].join("+"),
    ctrl: has("Ctrl"),
    alt: has("Alt"),
    shift: has("Shift"),
    meta: has("Meta"),
    code: key.length > 1 ? key : /\d/.test(key) ? `Digit${key}` : `Key${key}`,
  };
}

/** The part of Electron's `Input` that is read. */
export interface KeyInput {
  type: string;
  code: string;
  isAutoRepeat: boolean;
  control: boolean;
  alt: boolean;
  shift: boolean;
  meta: boolean;
}

/** The key in the app's own window, where both ends are told. */
export class KeyHere {
  private down = false;
  private timer: ReturnType<typeof setTimeout> | undefined;

  constructor(private readonly key: VoiceKey, private readonly tell: (phase: Phase) => void) {}

  feed(i: KeyInput): void {
    const { key } = this;
    if (this.down) {
      // Letting go of Ctrl first ends it too.
      if (i.type === "keyUp" && (i.code === key.code || /^(Control|Alt|Shift|Meta)/.test(i.code))) this.letGo();
      return;
    }
    if (i.type !== "keyDown" || i.isAutoRepeat || i.code !== key.code) return;
    if (i.control !== key.ctrl || i.alt !== key.alt || i.shift !== key.shift || i.meta !== key.meta) return;
    this.down = true;
    this.tell("down");
    this.timer = setTimeout(() => this.tell("held"), HELD_MS);
  }

  /** Also when the window is left with the key down: its end would not be told. */
  letGo(): void {
    clearTimeout(this.timer);
    if (!this.down) return;
    this.down = false;
    this.tell("up");
  }
}

/** The key in another window: only presses are told, repeated while it is down. */
export class KeyElsewhere {
  private last: number | null = null;
  private held = false;
  private timer: ReturnType<typeof setTimeout> | undefined;

  constructor(private readonly tell: (phase: Phase) => void) {}

  pressed(): void {
    const now = Date.now();
    clearTimeout(this.timer);
    let wait = FIRST_REPEAT_MS;
    if (this.last === null) this.tell("down");
    else {
      // The first repeat comes after a longer pause than the others, so it says nothing of how fast they come.
      wait = this.held ? Math.min(SLOWEST_REPEAT_MS, Math.max(FASTEST_END_MS, (now - this.last) * 3)) : SLOWEST_REPEAT_MS;
      if (!this.held) {
        this.held = true;
        this.tell("held");
      }
    }
    this.last = now;
    this.timer = setTimeout(() => this.letGo(), wait);
  }

  letGo(): void {
    clearTimeout(this.timer);
    if (this.last === null) return;
    this.last = null;
    this.held = false;
    this.tell("up");
  }
}

/** The key in another window on macOS. `watch` tells whether its modifiers are down, `false` last, and nothing after it is stopped. */
export class KeyElsewhereOnMac {
  private stop: (() => void) | null = null;
  private timer: ReturnType<typeof setTimeout> | undefined;

  constructor(private readonly tell: (phase: Phase) => void, private readonly watch: (saw: (isDown: boolean) => void) => () => void) {}

  pressed(): void {
    // Pressed again with its modifiers still down: the press before is over.
    this.letGo();
    const from = Date.now();
    this.tell("down");
    this.timer = setTimeout(() => this.letGo(), UNWATCHED_MS);
    this.stop = this.watch((isDown) => {
      if (!isDown) return this.letGo();
      // Never held by the clock alone: the watch begins late, and a tap may be over by then.
      clearTimeout(this.timer);
      this.timer = setTimeout(() => this.tell("held"), Math.max(0, from + HELD_MS - Date.now()));
    });
  }

  letGo(): void {
    clearTimeout(this.timer);
    if (this.stop === null) return;
    this.stop();
    this.stop = null;
    this.tell("up");
  }
}
