// A file the page saves, received a piece at a time.

/** Bytes per piece: a multiple of 3, so that every piece but the last is base64 without padding. */
export const PIECE_BYTES = 384 * 1024;

/** A name that stays in the folder it is written to and that both systems accept. */
export function safeName(raw: string): string {
  const name = raw
    .split(/[/\\]/).pop()!
    .replace(/[\u0000-\u001f\u007f<>:"|?*\u202a-\u202e\u2066-\u2069]/g, "_")
    .replace(/^\.+/, "")
    .trim();
  if (name === "") return "download";
  if (name.length <= 120) return name;
  const dot = name.lastIndexOf(".");
  const ext = dot > 0 && name.length - dot <= 12 ? name.slice(dot) : "";
  return name.slice(0, 120 - ext.length) + ext;
}

export interface Sink {
  write(base64: string): void;
  discard(): void;
}

interface Open {
  name: string;
  mime: string;
  pieces: number;
  next: number;
  sink: Sink;
}

export interface Piece {
  id: string;
  name: string;
  mime: string;
  seq: number;
  pieces: number;
  data: string;
}

/** Puts the pieces of each file in order. A piece out of order, or a failed write, ends that file. */
export class Incoming {
  private readonly files = new Map<string, Open>();

  constructor(private readonly open: (id: string, name: string) => Sink) {}

  /** `more`: ask the page for the next piece. `done`: the file is whole. */
  take(p: Piece): "more" | "done" | "failed" {
    let f = this.files.get(p.id);
    try {
      if (f === undefined) {
        if (p.seq !== 0 || p.pieces < 1) return "failed";
        f = { name: p.name, mime: p.mime, pieces: p.pieces, next: 0, sink: this.open(p.id, safeName(p.name)) };
        this.files.set(p.id, f);
      }
      if (p.seq !== f.next || p.pieces !== f.pieces) throw new Error("piece out of order");
      f.sink.write(p.data);
      f.next += 1;
    } catch {
      f?.sink.discard();
      this.files.delete(p.id);
      return "failed";
    }
    if (f.next < f.pieces) return "more";
    this.files.delete(p.id);
    return "done";
  }

  /** The page is gone, and with it the rest of every file. */
  dropAll(): void {
    for (const f of this.files.values()) f.sink.discard();
    this.files.clear();
  }
}
