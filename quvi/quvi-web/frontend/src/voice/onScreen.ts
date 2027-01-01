// What the page says it shows (`ui/update-model-context`, QAP-C20), and who made it show that: the person, or the voice by one of the
// page's tools. The page says only what, so a change that comes with a call, and does not contradict what was asked for, is the voice's.

/** People press through several things to get to one: only where they stop counts. */
const STILL_MS = 500;
/** A page may say what it shows a little after its tool has answered. */
const AFTER_CALL_MS = 400;
const TEXT_MAX = 4_000;
const NAME = 'on_screen';

type Values = Record<string, unknown>;

export const isOnScreen = (name: string) => name === NAME;

export class OnScreen {
  private text = '';
  private person = '';
  private told = '';
  private byPerson = false;
  private call: { args: Values; until: number } | null = null;
  private still: ReturnType<typeof setTimeout> | undefined;

  /** @param onMoved the person has changed what is shown, and has stopped changing it. `values` are the page's own names for it */
  constructor(first: unknown, private readonly onMoved: (values: Values) => void) {
    this.text = read(first).text;
  }

  look(): { result: Record<string, unknown> } {
    return { result: { shows: this.text || 'The app says nothing of itself', changedLastBy: this.byPerson ? 'the person' : 'you, or nobody', ...(this.person ? { personDidLast: this.person } : {}) } };
  }

  /** What the person changed since this was asked last, or empty. */
  news(): string {
    const { person, told } = this;
    this.told = person;
    return person === told ? '' : person;
  }

  says(context: unknown): void {
    const { text, values } = read(context);
    const first = !this.text;
    if (!text || text === this.text) return;
    this.text = text;
    this.byPerson = !first && !this.mine(values);
    if (!this.byPerson) return;
    this.person = text;
    clearTimeout(this.still);
    this.still = setTimeout(() => this.onMoved(values), STILL_MS);
  }

  /** The voice has the page do something. */
  async during<T>(args: Values, call: Promise<T>): Promise<T> {
    const mine = { args, until: Infinity };
    this.call = mine;
    try {
      return await call;
    } finally {
      mine.until = performance.now() + AFTER_CALL_MS;
    }
  }

  close(): void {
    clearTimeout(this.still);
  }

  private mine(values: Values): boolean {
    const { call } = this;
    return !!call && performance.now() < call.until
      && Object.entries(call.args).every(([name, asked]) => !Object.hasOwn(values, name) || same(values[name], asked));
  }
}

/** All that was asked for is what is shown. */
export function shows(values: Values, asked: Values): boolean {
  const names = Object.keys(asked);
  return names.length > 0 && names.every((name) => Object.hasOwn(values, name) && same(values[name], asked[name]));
}

const same = (a: unknown, b: unknown) => a === b || JSON.stringify(a) === JSON.stringify(b);

function read(context: unknown): { text: string; values: Values } {
  const { content, structuredContent } = (context ?? {}) as { content?: unknown; structuredContent?: unknown };
  const values = structuredContent && typeof structuredContent === 'object' && !Array.isArray(structuredContent) ? structuredContent as Values : {};
  const text = (Array.isArray(content) ? content : [])
    .map((c: { type?: unknown; text?: unknown } | null) => (c?.type === 'text' && typeof c.text === 'string' ? c.text : '')).filter(Boolean).join('\n');
  // Both: the words may leave out what the values say.
  return { text: [text, Object.keys(values).length > 0 ? JSON.stringify(values) : ''].filter(Boolean).join('\n').slice(0, TEXT_MAX), values };
}
