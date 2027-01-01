import type { CopyTold } from './copies';
import { frameNow } from './frame';
import { act, drawn, leftOut, shownNow, type Came, type Replying, type Shown } from './hands';
import { addressNow, goTo } from './places';
import { screenNow, type Screen } from './situation';

// One step the agent asks of the person's screen (ControlScreen), and what stands there after it.

interface Outcome { ok: boolean; reason?: string; found?: { id: string; name: string }[]; sound?: { volume?: number; device?: string }; reloads?: true; match?: { count: number; at: number; where?: string; line?: string }; leftOut?: string[]; downloaded?: Came; files?: string[]; copied?: CopyTold; replying?: Replying; enter?: boolean }

const text = (value: unknown) => (typeof value === 'string' ? value : '');

async function go(step: Record<string, unknown>): Promise<Outcome> {
  const from = addressNow();
  const went = await goTo(text(step.place), text(step.name), text(step.id));
  if (went.kind === 'moved') {
    await drawn(DRAWN_MS);
    // A screen may send them back where they came from.
    return addressNow() === from ? { ok: false, reason: 'stayed' } : { ok: true };
  }
  const found = went.kind === 'several' ? went.found : went.kind === 'none' ? went.others : undefined;
  return { ok: false, reason: went.kind, ...(found ? { found } : {}) };
}

/** A screen just come to has asked the server by then. */
const DRAWN_MS = 500;

export type Worked = Screen & Shown & { did: Outcome; frame: ReturnType<typeof frameNow> };

/** @param onGoes given what loads the page anew: to be called once the agent has this answer */
export async function workScreen(step: Record<string, unknown>, onGoes: (go: () => void) => void = () => undefined): Promise<Worked> {
  const doing = async (): Promise<Outcome> => {
    if (step.action === 'look') return { ok: true };
    if (step.action === 'go') return go(step);
    const did = await act({ action: text(step.action), ref: text(step.ref), value: text(step.value) }, true);
    const finding = 'found' in did && did.found ? { match: { count: did.found.count, at: did.found.at, where: did.found.where, line: did.found.line }, leftOut: leftOut(did.found) } : {};
    const copying = 'copied' in did && did.copied ? { copied: did.copied } : {};
    if (!did.ok) return { ok: false, reason: did.reason, ...finding, ...('files' in did ? { files: did.files } : {}), ...copying, ...(did.reason === 'press' || did.reason === 'their-press' ? { enter: did.enter } : {}) };
    if (did.goes) onGoes(did.goes);
    // The name of a device stays in the browser.
    return { ok: true, ...finding, ...(did.downloaded ? { downloaded: did.downloaded } : {}), ...copying, ...(did.replying ? { replying: did.replying } : {}), ...(did.goes ? { reloads: true as const } : {}), ...(did.sound ? { sound: { volume: did.sound.volume, device: did.sound.device } } : {}) };
  };
  const did = await doing().catch((): Outcome => ({ ok: false, reason: 'failed' }));
  return { ...await screenNow(), ...shownNow(), frame: frameNow(), did };
}
