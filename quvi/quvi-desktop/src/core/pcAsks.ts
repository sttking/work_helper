// What an agent's action on this PC's files is asked for, once the file's place is open (core/pcPlaces.ts). Pure.
import { SECRET_NAME } from "./commandRules";

/** How many files that stood before the turn it may delete, save or move before the person is asked, each counted apart. */
export const ASK_ABOVE = 10;

const SECRET_NAME_KO = /(비밀번호|패스워드|비번)/;
const ENV_FILE = /^\.env(\..+)?$/i;
// Only forms that are a key and nothing else: business papers are full of long numbers.
const SECRET_CONTENT =
  /-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY(?: BLOCK)?-----|\b(?:AKIA|ASIA)[0-9A-Z]{16}\b|\bgh[pousr]_[A-Za-z0-9]{36,}\b|\bgithub_pat_[A-Za-z0-9_]{60,}\b|\bxox[abprs]-[A-Za-z0-9-]{20,}|\bAIza[0-9A-Za-z_-]{35}\b|\bsk-ant-[A-Za-z0-9_-]{20,}/;

// Windows drops trailing dots and spaces, so "a.bat." is a.bat.
const nameOf = (name: string): string => name.replace(/[. ]+$/, "");

export function looksSecret(name: string, text: string | null): boolean {
  const n = nameOf(name);
  return SECRET_NAME.test(n) || ENV_FILE.test(n) || SECRET_NAME_KO.test(n) || (text !== null && SECRET_CONTENT.test(text));
}

/** Where programs keep keys and logins under a person's home. */
const SECRET_PLACE = /^\.(ssh|aws|kube|gnupg|docker|netrc|git-credentials|pgpass)$/i;

/** Whether a name on `path` says that keys or passwords are kept there. */
export const secretPath = (path: string): boolean => path.split(/[\\/]/).some((n) => SECRET_PLACE.test(n) || looksSecret(n, null));

/** The first path a script names where keys or passwords are kept, as it is written there; null when it names none. */
export function secretPlace(script: string): string | null {
  const words = script.split(/[\s"'`;|&<>(){}[\],=]+/);
  // A bare word is a file only by its form: `secret` may be what is searched for, and `$_.Key` is a property.
  const file = (w: string): boolean => /[\\/]/.test(w) || SECRET_PLACE.test(w) || ENV_FILE.test(w) || /^id_\w+$/i.test(w) || /^[^.$][^$]*\.\w+$/.test(w);
  return words.find((w) => file(w) && secretPath(w)) ?? null;
}

const RUNS = new Set(
  ("exe com scr pif cpl msi msp mst msix msixbundle appx appxbundle appinstaller bat cmd ps1 psm1 psd1 ps1xml vbs vbe js jse ws wsf wsh wsc sct hta " +
    "lnk url website scf library-ms search-ms settingcontent-ms reg inf jar jnlp py pyw rb pl sh chm hlp msc gadget application " +
    "appref-ms rdp iqy slk dll ocx sys xll wll diagcab iso img vhd vhdx " +
    "docm dotm xlsm xltm xlam xlsb pptm potm ppam ppsm sldm").split(" "),
);

const has = (bytes: Uint8Array, s: string, wide = false): boolean =>
  Buffer.from(bytes.buffer, bytes.byteOffset, bytes.byteLength).includes(s, 0, wide ? "utf16le" : "latin1");

/** Whether the file runs, or holds macros that run, when it is opened — by its name or by its whole content. */
export function runs(name: string, content: Uint8Array | null): boolean {
  const n = nameOf(name).toLowerCase();
  const dot = n.lastIndexOf(".");
  if (dot >= 0 && RUNS.has(n.slice(dot + 1))) return true;
  if (content === null) return false;
  const head = (...b: number[]): boolean => b.every((v, i) => content[i] === v);
  if (head(0x4d, 0x5a) || head(0x23, 0x21) || head(0x4c, 0, 0, 0, 0x01, 0x14, 0x02, 0)) return true;
  if (head(0x50, 0x4b)) return has(content, "vbaProject.bin");
  // The old Office container keeps its macros in a storage of this name.
  return head(0xd0, 0xcf, 0x11, 0xe0) && has(content, "_VBA_PROJECT", true);
}

export type CountedAct = "save" | "move" | "delete";

/** The files that stood before a turn and that it has changed, by act. One object a turn; a file changed twice by one act counts once. */
export class TurnChanges {
  private readonly done: Record<CountedAct, Set<string>> = { save: new Set(), move: new Set(), delete: new Set() };

  constructor(private readonly askAbove: number = ASK_ABOVE) {}

  /** Whether this act on these files (a folder as the files in it) is asked first. `files` are their real places. */
  asks(act: CountedAct, files: readonly string[]): boolean {
    return new Set([...this.done[act], ...files.map((f) => f.toUpperCase())]).size > this.askAbove;
  }

  did(act: CountedAct, files: readonly string[]): void {
    for (const f of files) this.done[act].add(f.toUpperCase());
  }
}
