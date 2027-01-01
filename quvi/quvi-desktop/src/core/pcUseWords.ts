// How each thing of this PC is called where a person reads it: in the window that asks and in the list of what is allowed.
import { say } from "./i18n";
import type { AskWay } from "./pcShell";
import type { Thing, UseGrant } from "./pcUse";
import { visible } from "./visible";

interface Words {
  word: string;
  /** What agents do with it once it is allowed. */
  note: string;
  /** What the agent can do by it, as the list of what is allowed calls it. */
  can: string;
}

const WORDS: Record<Thing, () => Words> = {
  camera: () => ({ word: say("use.camera"), note: say("use.cameraNote"), can: say("use.cameraCan") }),
  microphone: () => ({ word: say("use.microphone"), note: say("use.microphoneNote"), can: say("use.microphoneCan") }),
  speaker: () => ({ word: say("use.speaker"), note: say("use.speakerNote"), can: say("use.speakerCan") }),
  screen: () => ({ word: say("use.screen"), note: say("use.screenNote"), can: say("use.screenCan") }),
  mouse: () => ({ word: say("use.mouse"), note: say("use.mouseNote"), can: say("use.mouseCan") }),
  keyboard: () => ({ word: say("use.keyboard"), note: say("use.keyboardNote"), can: say("use.keyboardCan") }),
  shell: () => ({ word: say("use.shell"), note: say("use.shellNote"), can: say("use.shellCan") }),
};

export const wordsOf = (thing: Thing): Words => WORDS[thing]();

/** A grant, called by what agents do with it. */
export const canOf = (g: Pick<UseGrant, "thing" | "name">): string => (g.name === null ? wordsOf(g.thing).can : `${wordsOf(g.thing).can} · ${visible(g.name)}`);

const ASKS: Record<AskWay, () => [string, string]> = {
  risky: () => [say("use.askRisky"), say("use.rowRisky")],
  never: () => [say("use.askNever"), say("use.rowNever")],
  always: () => [say("use.askAlways"), say("use.rowAlways")],
};
export const askWords = (way: AskWay): string => ASKS[way]()[0];
/** In a grant's row: which commands are still asked about; nothing for what is no command line. */
export const askedOf = (g: UseGrant): string[] => (g.ask === undefined ? [] : [ASKS[g.ask]()[1]]);
