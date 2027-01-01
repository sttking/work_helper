// What the server is told of a grant, its end, a block and an unblock (PCF-C6), kept on this PC until the server took it: the
// app's window works without the server. None of it names a place.
import { createHash } from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { errorText } from "../../core/format";
import { ApiError, type QuringApi } from "../api";
import { SERVER_ORIGIN } from "../config";

interface File {
  /** Whose sign-in the server last said it was, by the sign-in's fingerprint: started without the server, the app knows the person by it. */
  last: { who: string; session: string } | null;
  untold: { who: string; path: string; body: unknown }[];
}

export class PcTold {
  private kept: File | null = null;
  /** One is kept after another: a grant's end heard before the grant would leave the grant standing on the server. */
  private keeping: Promise<void> = Promise.resolve();
  private wanted = false;
  private sending = false;

  constructor(
    private readonly file: string,
    private readonly api: Pick<QuringApi, "postJson" | "sessionCookie">,
  ) {}

  tell(at: string, body: unknown): void {
    this.inOrder(async () => {
      const who = await this.who();
      if (who === null) {
        // Nobody the server named: kept, it could be recorded as another person's.
        void this.api.postJson(at, body).catch((e: unknown) => this.notTold(at, e));
        return;
      }
      const f = this.read();
      this.write({ ...f, untold: [...f.untold, { who, path: at, body }] });
      void this.send();
    });
  }

  /** The link is up, for this person: what the server was not told is sent. */
  account(user: string): void {
    this.inOrder(async () => {
      const session = await this.session();
      const last = session === null ? null : { who: `${SERVER_ORIGIN} ${user}`, session };
      const f = this.read();
      if (last?.who !== f.last?.who || last?.session !== f.last?.session) this.write({ ...f, last });
      void this.send();
    });
  }

  private inOrder(step: () => Promise<void>): void {
    this.keeping = this.keeping.then(step).catch((e: unknown) => console.warn("[pc-files]", errorText(e)));
  }

  private async send(): Promise<void> {
    this.wanted = true;
    if (this.sending) return;
    this.sending = true;
    try {
      while (this.wanted) {
        this.wanted = false;
        await this.sendAll();
      }
    } catch (e) {
      console.warn("[pc-files]", errorText(e));
    } finally {
      this.sending = false;
    }
  }

  private async sendAll(): Promise<void> {
    for (;;) {
      const who = await this.who();
      const next = this.read().untold.find((x) => x.who === who);
      if (!next) return;
      try {
        await this.api.postJson(next.path, next.body);
      } catch (e) {
        this.notTold(next.path, e);
        // One the server will never take must not hold back the others.
        if (!(e instanceof ApiError && e.status === 400)) return;
      }
      const f = this.read();
      this.write({ ...f, untold: f.untold.filter((x) => x !== next) });
    }
  }

  private notTold(at: string, e: unknown): void {
    console.warn("[pc-files] the server was not told:", at, errorText(e));
  }

  private async session(): Promise<string | null> {
    const cookie = await this.api.sessionCookie();
    return cookie === null ? null : createHash("sha256").update(cookie).digest("hex");
  }

  private async who(): Promise<string | null> {
    const session = await this.session();
    const last = this.read().last;
    return last !== null && last.session === session ? last.who : null;
  }

  private read(): File {
    if (this.kept) return this.kept;
    try {
      const f = JSON.parse(fs.readFileSync(this.file, "utf8")) as File;
      if (!Array.isArray(f.untold) || f.last === undefined) throw new Error("not a list of what is to be told");
      return (this.kept = f);
    } catch (e) {
      if ((e as NodeJS.ErrnoException).code !== "ENOENT") console.warn("[pc-files] what the server was not told cannot be read");
      return (this.kept = { last: null, untold: [] });
    }
  }

  private write(next: File): void {
    // Held in memory all the same when the disk does not take it.
    this.kept = next;
    try {
      fs.mkdirSync(path.dirname(this.file), { recursive: true });
      const tmp = this.file + ".tmp";
      fs.writeFileSync(tmp, JSON.stringify(next), { mode: 0o600, flush: true });
      fs.renameSync(tmp, this.file);
    } catch {
      console.warn("[pc-files] what the server was not told could not be written");
    }
  }
}
