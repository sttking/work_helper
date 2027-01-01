// This PC's own record, for the person, of what was done with its files and what was refused as closed (PCF-C6). It is never
// sent, and never in the app's log, which can be.
import fs from "node:fs";
import path from "node:path";

export interface RecordLine {
  at: string;
  act: "find" | "read" | "refused" | "left" | "save" | "create" | "move" | "delete" | "restore" | "open" | "block" | "notBlocked" | "unblock" | "grant" | "end" | "ran";
  /** A place on this PC; for a find, null; for a command, its text. */
  path: string | null;
  sha256?: string;
  /** The fingerprint of what stood there before a change. */
  was?: string;
  /** For a move, where it stood. */
  from?: string;
  /** For a find, how many files it told; for a refusal, which list; for a grant's end, why. */
  note?: string;
}

/** Past this the older half goes: the record is text beside the person's own files, not a store that may fill the disk. */
const MAX_BYTES = 4 * 1024 * 1024;

export class PcRecord {
  constructor(private readonly file: string) {}

  add(line: Omit<RecordLine, "at">): void {
    try {
      fs.mkdirSync(path.dirname(this.file), { recursive: true });
      fs.appendFileSync(this.file, JSON.stringify({ at: new Date().toISOString(), ...line }) + "\n", { mode: 0o600 });
      if (fs.statSync(this.file).size > MAX_BYTES) {
        const lines = fs.readFileSync(this.file, "utf8").split("\n");
        fs.writeFileSync(this.file, lines.slice(lines.length >> 1).join("\n"), { mode: 0o600 });
      }
    } catch {
      console.warn("[pc-files] the record could not be written");
    }
  }

  /** The newest first. */
  last(count: number): RecordLine[] {
    let text: string;
    try {
      text = fs.readFileSync(this.file, "utf8");
    } catch {
      return [];
    }
    const lines = text.split("\n").filter((l) => l !== "");
    return lines
      .slice(-count)
      .reverse()
      .flatMap((l) => {
        try {
          return [JSON.parse(l) as RecordLine];
        } catch {
          return [];
        }
      });
  }
}
