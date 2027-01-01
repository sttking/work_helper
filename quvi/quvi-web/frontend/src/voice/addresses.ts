// The web addresses that came before the model in this talk: on the screen, from a tool, from the agent, or said. A model asked for "that
// address" makes one up as readily as it copies one, and nobody hears the difference.

const ADDRESS = /https?:\/\/[^\s<>"'`\\|]+/gi;
const MOST_KEPT = 200;

/** Where the words around an address go on: at a bracket that closes one opened before it, or at the end of bold type. */
const endOf = (run: string): number => {
  const open: string[] = [];
  for (let i = 0; i < run.length; i += 1) {
    const at = '([{'.indexOf(run[i]);
    if (at >= 0) open.push(')]}'[at]);
    else if (')]}'.includes(run[i]) && open.pop() !== run[i]) return i;
    else if (run.startsWith('**', i)) return i;
  }
  return run.length;
};

const trimmed = (address: string) => address.replace(/[.,;:!?\u2026*_~]+$/, '');

const found = (text: string): string[] => {
  const all: string[] = [];
  const runs = new RegExp(ADDRESS);
  const from = text.normalize('NFC');
  for (let run = runs.exec(from); run; run = runs.exec(from)) {
    const end = endOf(run[0]);
    all.push(run[0].slice(0, end));
    // Another may follow in the same run: [address](address).
    runs.lastIndex = run.index + end;
  }
  return all;
};
export const addressesIn = (text: string): string[] => [...new Set(found(text).map(trimmed))];
/** What was cut short to fit, such as a title, holds only the beginning of its address. */
const isCut = (address: string) => /(\u2026|\.{3})$/.test(address);

const same = (address: string) => address.replace(/\/+$/, '').toLowerCase();

export class Addresses {
  private kept: string[] = [];

  /** Whatever the model was given, a tool's result or words. */
  see(given: unknown): void {
    const text = typeof given === 'string' ? given : JSON.stringify(given) ?? '';
    const whole = [...new Set(found(text).filter((one) => !isCut(one)).map(trimmed))];
    this.kept = [...this.kept.filter((one) => !whole.includes(one)), ...whole].slice(-MOST_KEPT);
  }

  /** Those in the text that were never there. */
  unknownIn(text: string): string[] {
    const known = new Set(this.kept.map(same));
    return addressesIn(text).filter((one) => !known.has(same(one)));
  }

  /** Those that lead out of the console, the newest last. */
  latest(most: number): string[] {
    return this.kept.filter((one) => !one.startsWith(`${window.location.origin}/`)).slice(-most);
  }
}
