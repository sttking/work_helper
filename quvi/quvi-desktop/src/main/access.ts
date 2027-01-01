// Whether the person is signed in, and so whether the relay link runs. What the app keeps for a person's conversations ends as the
// link is stopped (main.ts, `link.onDown`), so an end of the sign-in stops it at once, before another person's sign-in starts it.
import type { QuringApi } from "./api";
import type { ServerLink } from "./relay/link";

export interface AccessDeps {
  api: Pick<QuringApi, "signedIn">;
  link: Pick<ServerLink, "start" | "stop">;
  /** Reads again what depends on the sign-in; the link starts or stops after it. */
  reread(signedIn: boolean): Promise<void>;
  changed(): void;
}

export class Access {
  private now = false;
  /** How many sign-ins ended here: an answer asked for before the last end is about a sign-in that is gone. */
  private ends = 0;

  constructor(private readonly d: AccessDeps) {}

  get signedIn(): boolean {
    return this.now;
  }

  /** The sign-in there was is over: signed out, or another sign-in took its place. */
  ended(): void {
    this.ends++;
    this.set(false);
    this.d.link.stop();
  }

  /** Asks the server. No answer keeps the last one. True when the answer changed. */
  async refresh(): Promise<boolean> {
    const ends = this.ends;
    const answer = await this.d.api.signedIn();
    if (ends !== this.ends) return false;
    const changed = this.set(answer ?? this.now);
    await this.d.reread(this.now);
    if (this.now) this.d.link.start();
    else this.d.link.stop();
    return changed;
  }

  private set(signedIn: boolean): boolean {
    if (signedIn === this.now) return false;
    this.now = signedIn;
    this.d.changed();
    return true;
  }
}
