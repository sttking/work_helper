// One press of the logo or of the key: short, it is a tap; longer, it is a hold that ends when it is let go.

const HOLD_MS = 350;

export interface Presses {
  tap: () => void;
  hold: () => void;
  letGo: () => void;
}

export class Press {
  private timer: ReturnType<typeof setTimeout> | undefined;
  private state: 'up' | 'down' | 'held' = 'up';

  constructor(private readonly does: Presses) {}

  down(): void {
    if (this.state !== 'up') return;
    this.state = 'down';
    this.timer = setTimeout(() => this.held(), HOLD_MS);
  }

  /** Also called by whoever measures the time itself. */
  held(): void {
    clearTimeout(this.timer);
    if (this.state === 'held') return;
    this.state = 'held';
    this.does.hold();
  }

  up(): void {
    clearTimeout(this.timer);
    const { state } = this;
    this.state = 'up';
    if (state === 'down') this.does.tap();
    else if (state === 'held') this.does.letGo();
  }

  /** Let go, as told by the desktop app, which tells of a hold itself and measures it. */
  told(): void {
    if (this.state === 'up') this.does.tap();
    else this.up();
  }

  /** It was no press: the logo is dragged, or the window went away under it. A hold still ends. */
  cancel(): void {
    clearTimeout(this.timer);
    const { state } = this;
    this.state = 'up';
    if (state === 'held') this.does.letGo();
  }
}
