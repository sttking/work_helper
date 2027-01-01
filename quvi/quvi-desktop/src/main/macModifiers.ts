// Whether Ctrl, Alt, Shift and Meta of the voice's key are still down, on macOS: a global shortcut there tells of its press alone.
// Read with the system's own osascript, and only from a press until its end. These four are all it reads: the state of any other key
// would need the Input Monitoring permission, and would be more than the app is to know.
import { type ChildProcess, spawn } from "node:child_process";
import type { VoiceKey } from "../core/voiceKey";

/** `NSEventModifierFlags`. */
const FLAGS = { shift: 1 << 17, ctrl: 1 << 18, alt: 1 << 19, meta: 1 << 20 } as const;

/** Says `down` if they are, and ends when one of them is let go: also by itself, should the app be gone. */
export const MODIFIERS_SCRIPT = `
ObjC.import("Cocoa");
function run(argv) {
  const all = Number(argv[0]);
  const isDown = () => (Number($.NSEvent.modifierFlags) & all) === all;
  if (!isDown()) return;
  $.NSFileHandle.fileHandleWithStandardOutput.writeData($("down\\n").dataUsingEncoding($.NSUTF8StringEncoding));
  while (isDown()) $.NSThread.sleepForTimeInterval(0.02);
}`;

const osascript = (args: string[]): ChildProcess => spawn("/usr/bin/osascript", args, { stdio: ["ignore", "pipe", "ignore"] });

/** Tells `true` once they are seen down, and `false` once at the end, also when they cannot be read. Nothing after it is stopped. */
export function watchModifiers(key: VoiceKey, saw: (isDown: boolean) => void, start = osascript): () => void {
  let isOver = false;
  const all = (Object.keys(FLAGS) as (keyof typeof FLAGS)[]).reduce((sum, m) => (key[m] ? sum | FLAGS[m] : sum), 0);
  const child = start(["-l", "JavaScript", "-e", MODIFIERS_SCRIPT, String(all)]);
  const end = () => {
    if (isOver) return;
    isOver = true;
    saw(false);
  };
  child.stdout?.once("data", () => {
    if (!isOver) saw(true);
  });
  child.on("error", end);
  child.on("close", end);
  return () => {
    isOver = true;
    child.kill();
  };
}
