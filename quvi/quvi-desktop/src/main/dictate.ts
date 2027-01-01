// Speaking into the window the person is in: its key, Esc while it listens, and the text put at that window's caret by
// `quring-type.exe`. The console's page has the microphone and writes the sound down; the text passes through here and is kept only
// while the small window offers it for copying. Neither is logged.
import { execFile } from "node:child_process";
import { existsSync } from "node:fs";
import { join } from "node:path";
import { BrowserWindow, clipboard, globalShortcut } from "electron";
import type { NativeDictateEvent } from "@contracts/native";
import { DictateKey, type Dictating, type Front, type NotTyped, parseFront, parseTyped } from "../core/dictateKey";
import { KeyElsewhere, parseVoiceKey } from "../core/voiceKey";
import { WebChannel } from "../shared/web";
import type { Voice } from "./voice";
import type { MainWindow } from "./window";
import { say } from "../core/i18n";

const ANSWER_MS = 20_000;
/** A text that was typed is said to be for so long. */
const DONE_MS = 1_200;
/** What was refused is said for so long, where there is no text to keep. */
const SAID_MS = 5_000;
const MOST = 20_000;

const NOT_TYPED: Record<NotTyped, string> = {
  get moved() { return say("dictate.otherWindow"); },
  get above() { return say("dictate.elevated"); },
  get keys() { return say("dictate.keys"); },
  get failed() { return say("dictate.failed"); },
};

export const typeHelper = (): string => join(process.resourcesPath, "hold", "quring-type.exe");

/** Runs the helper: its one line of answer, or "" when it did not answer. The text goes by standard input, which no process list shows. */
export function runHelper(exe: string, args: string[], text = ""): Promise<string> {
  return new Promise((resolve) => {
    const child = execFile(exe, args, { windowsHide: true, timeout: ANSWER_MS, encoding: "utf8" }, (_e, out) => resolve(out));
    child.stdin?.on("error", () => undefined);
    child.stdin?.end(text, "utf8");
  });
}

export class Dictate {
  private state: Dictating = "off";
  private front: Promise<Front | null> = Promise.resolve(null);
  private registered: string | null = null;
  private left = "";
  /** The person has `left` on the clipboard: it stays in the small window, but a restart loses nothing of it. */
  private copied = false;
  /** The page was told to begin, so it will answer. */
  private begun = false;
  private timer: ReturnType<typeof setTimeout> | undefined;
  /** A late answer belongs to the dictation it was asked for. */
  private turn = 0;
  private readonly rules = new DictateKey(() => this.state, (what) => (what === "start" ? this.start() : this.finish()));
  private readonly key = new KeyElsewhere((phase) => this.rules.feed(phase));

  constructor(private readonly window: MainWindow, private readonly voice: Voice, private readonly helper: (args: string[], text?: string) => Promise<string> = (args, text) => runHelper(typeHelper(), args, text)) {
    const { webContents: page } = window;
    page.on("did-navigate", () => this.reset());
    page.on("render-process-gone", () => this.reset());
    voice.onDictation((what) => {
      if (what === "copy") {
        clipboard.writeText(this.left);
        this.copied = true;
      } else this.cancel();
    });
  }

  static offered(): boolean {
    return process.platform === "win32" && existsSync(typeHelper());
  }

  /** The key the page names; empty for none. */
  setKey(raw: unknown): void {
    const key = typeof raw === "string" ? parseVoiceKey(raw) : null;
    if (key?.accelerator === this.registered) return;
    this.key.letGo();
    if (this.registered !== null) globalShortcut.unregister(this.registered);
    this.registered = null;
    if (key === null) return;
    let ok = false;
    try {
      ok = globalShortcut.register(key.accelerator, () => this.key.pressed());
    } catch {
      // Not a key this system can give.
    }
    if (ok) this.registered = key.accelerator;
    this.tell({ what: "taken", taken: !ok });
  }

  /** How loud the person is, from the page. */
  level(raw: unknown): void {
    if (this.state === "listening") this.voice.level(raw);
  }

  /** What the page wrote down: the text, or why there is none. */
  async text(raw: unknown): Promise<void> {
    if (this.state === "off" || typeof raw !== "object" || raw === null) return;
    const { text, why } = raw as { text?: unknown; why?: unknown };
    const said = typeof text === "string" ? text.slice(0, MOST).trim() : "";
    const turn = this.turn;
    this.state = "writing";
    if (said === "") return this.end(typeof why === "string" && why ? why.slice(0, 200) : say("dictate.nothing"), "", SAID_MS);
    // Text with pieces missing is the person's to judge, not to be found later in a command.
    if (typeof why === "string" && why) return this.end(why.slice(0, 200), said);
    const front = await this.front;
    if (turn !== this.turn) return;
    if (front === null) return this.end(NOT_TYPED.failed, said);
    const typed = parseTyped(await this.helper(["type", front.window], said));
    if (turn !== this.turn) return;
    if (typed.typed) this.end(say("dictate.inserted"), "", DONE_MS);
    else this.end(typed.some ? say("dictate.partial") : NOT_TYPED[typed.why], said);
  }

  /** Something said has not reached a window or the clipboard yet. */
  holds(): boolean {
    return this.state !== "off" || (this.left !== "" && !this.copied);
  }

  close(): void {
    this.reset();
  }

  private start(): void {
    // In the app's own windows a word must not reach a button or a password field; the console has a microphone of its own there.
    if (BrowserWindow.getFocusedWindow()) return this.tell({ what: "here" });
    clearTimeout(this.timer);
    this.left = "";
    const turn = ++this.turn;
    this.state = "listening";
    this.begun = false;
    this.front = this.helper(["where"]).then(parseFront);
    void this.front.then((f) => {
      if (turn !== this.turn || f === null) return;
      // A system dialog of the app's own (a question before a delete) is no BrowserWindow, so only its process tells.
      if (f.process === process.pid) {
        this.cancel();
        return this.tell({ what: "here" });
      }
      if (this.state !== "listening" || !f.above) return;
      this.tell({ what: "cancel" });
      this.end(NOT_TYPED.above, "", SAID_MS);
    });
    globalShortcut.register("Escape", () => this.cancel());
    this.show(say("dictate.listening"), "hearing");
    const { webContents: page } = this.window;
    // A browser opens a microphone only for a press in the page. This one was the person's, but the page did not see it.
    void page.executeJavaScript("0", true).catch(() => undefined).then(() => {
      if (turn !== this.turn) return;
      this.begun = true;
      this.tell({ what: "start" });
    });
  }

  private finish(): void {
    // Nothing was heard yet, and the page would not answer.
    if (!this.begun) return this.cancel();
    this.state = "writing";
    this.tell({ what: "finish" });
    this.show(say("dictate.writing"), "thinking");
  }

  private cancel(): void {
    if (this.state !== "off") this.tell({ what: "cancel" });
    this.off();
    this.voice.dictation(null);
  }

  /** Over: says how it went, with the text that is still to be copied, and goes by itself when there is none. */
  private end(words: string, left: string, forMs?: number): void {
    this.off();
    this.left = left;
    this.copied = false;
    this.show(words, "closed", left);
    if (forMs !== undefined) this.timer = setTimeout(() => this.voice.dictation(null), forMs);
  }

  private off(): void {
    clearTimeout(this.timer);
    this.turn++;
    this.state = "off";
    this.left = "";
    globalShortcut.unregister("Escape");
  }

  private reset(): void {
    if (this.state !== "off") this.cancel();
    this.setKey("");
  }

  private show(words: string, state: "hearing" | "thinking" | "closed", left = ""): void {
    this.voice.dictation({ state, words, text: left, copy: left !== "" });
  }

  private tell(event: NativeDictateEvent): void {
    const { webContents: page } = this.window;
    if (!page.isDestroyed()) page.send(WebChannel.dictateEvent, event);
  }
}
