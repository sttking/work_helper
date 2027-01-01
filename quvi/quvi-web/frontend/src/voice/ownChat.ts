import { createSession } from '../session/api';

/** The one conversation a person without a default chat speaks into, opened with the first words that need it. */
export class OwnChat {
  private opened: Promise<string> | null = null;
  private id: string | null = null;

  /** @param id the one a page before this one spoke into */
  constructor(id: string | null = null) {
    this.id = id;
    if (id !== null) this.opened = Promise.resolve(id);
  }

  get now(): string | null {
    return this.id;
  }

  open(): Promise<string> {
    if (this.opened) return this.opened;
    const opening = createSession().then(({ id }) => this.id = id);
    this.opened = opening;
    opening.catch(() => { if (this.opened === opening) this.opened = null; });
    return opening;
  }

  /** That conversation takes no words any more: the next ones open another. */
  left(sessionId: string): void {
    if (this.id === sessionId) this.opened = this.id = null;
  }
}
