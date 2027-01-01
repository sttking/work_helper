// Remote paths and names the app builds commands from: nothing from the server or a tool call is put into a shell line
// unquoted, and a package's name must be a plain file name.
import { say } from "./i18n";

// Control characters (C0 except tab, DEL, C1) — never part of a name the app accepts.
const CONTROL = /[\u0000-\u0008\u000a-\u001f\u007f-\u009f]/;

/** One argument for a POSIX shell: single-quoted, single quotes inside closed and escaped. */
export function shellQuote(s: string): string {
  return "'" + s.replace(/'/g, `'\\''`) + "'";
}

/** `name` when it is a file name with no directory part; throws, in words, otherwise. */
export function checkBasename(name: string): string {
  if (name === "" || name === "." || name === ".." || name.includes("/") || name.includes("\\") || CONTROL.test(name)) {
    throw new Error(say("files.badName", { name: JSON.stringify(name) }));
  }
  return name;
}
