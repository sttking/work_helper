// Where a download lands without asking (main/downloads.ts): the server's name in the downloads folder, made safe for a
// file name on Windows and macOS, and `name (1).ext` when a file — or a download still under way — already has it.

const UNSAFE = /[\u0000-\u001f\u007f<>:"/\\|?*]/g;
/** Windows' device names, which no file may take with any extension. */
const RESERVED = /^(con|prn|aux|nul|com[1-9]|lpt[1-9])(\..*)?$/i;
/** Endings kept whole when a number goes in: `a (1).tar.gz`, not `a.tar (1).gz`. */
const DOUBLE = /\.tar\.(gz|bz2|xz|zst)$/i;

/** The server's suggested name as one safe file name; `download` when nothing is left of it. */
export function safeFileName(suggested: string): string {
  const base = suggested.split(/[/\\]/).pop() ?? "";
  let name = base.replace(UNSAFE, "_").replace(/[. ]+$/, "").trim();
  if (name === "" || /^\.+$/.test(name)) name = "download";
  if (RESERVED.test(name)) name = "_" + name;
  return name;
}

/** `name` with ` (n)` before its ending — the ending a dot-file's leading dot does not start. */
export function numbered(name: string, n: number): string {
  const double = DOUBLE.exec(name);
  const dot = double ? double.index : name.lastIndexOf(".");
  const at = dot > 0 ? dot : name.length;
  return `${name.slice(0, at)} (${n})${name.slice(at)}`;
}

/** The first of `name`, `name (1)`, `name (2)`, … that `taken` says is free. */
export function freeName(name: string, taken: (candidate: string) => boolean): string {
  if (!taken(name)) return name;
  for (let n = 1; ; n++) {
    const c = numbered(name, n);
    if (!taken(c)) return c;
  }
}
