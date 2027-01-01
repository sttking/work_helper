import workletUrl from './sound.worklet.js?url&no-inline';
import weightsUrl from './speech.bin?url&no-inline';
import EarWorker from './ear.worker?worker';
import type { Speech } from './ear';
import type { FromEar, ToEar } from './ear.worker';
import { gainOf, onSound, soundChoice } from './devices';
import { Patch, type PatchEvents } from './patch';

// The one place that holds the microphone and the speaker. Sound goes in at 24 kHz as the voice model gives it, and comes out at 16 kHz
// as the voice model takes it.

const RATE = 48_000;

export interface SoundEvents extends Pick<PatchEvents, 'onDeaf' | 'onLost' | 'onTaking' | 'onRefused' | 'keepsMic'> {
  /** The person's voice began, goes on or is over. */
  onSpeech: (speech: Speech) => void;
  /** The browser holds the sound back, or no longer does: nothing given to it is played until then. */
  onBlocked?: (blocked: boolean) => void;
  /** What the microphone heard, 32 ms at a time, whether or not anybody speaks. */
  onHeard: (pcm: Int16Array) => void;
}

export interface Sound {
  play: (pcm: ArrayBuffer) => void;
  /** Resolves true once all that was given to play before has been played, false when it was dropped. */
  played: () => Promise<boolean>;
  /** Stops where it is; {@link resume} goes on from there. */
  stop: () => void;
  resume: () => void;
  /** Throws away what was not played yet. */
  drop: () => void;
  /** While true, nothing said is heard: silence comes in the microphone's place. */
  mute: (muted: boolean) => void;
  /** How loud the last 32 ms were, as the root mean square. */
  level: () => { heard: number; played: number };
  close: () => void;
}

type FromWorklet = { heard: Float32Array; played: Float32Array } | { reached: number } | { dropped: number[] };

export function canSpeak(): boolean {
  return typeof AudioWorkletNode !== 'undefined' && typeof Worker !== 'undefined' && !!navigator.mediaDevices?.getUserMedia;
}

const toPcm = (sound: Float32Array) => Int16Array.from(sound, (v) => Math.max(-1, Math.min(1, v)) * 32_767);

const rms = (sound: Float32Array) => Math.sqrt(sound.reduce((sum, v) => sum + v * v, 0) / sound.length);

/** Takes the microphone and starts to listen. Rejects when the person or the browser does not give it. */
export async function openSound({ onSpeech, onHeard, onBlocked, onDeaf, onLost, onTaking, onRefused, keepsMic }: SoundEvents): Promise<Sound> {
  const closing: (() => void)[] = [];
  const close = () => { for (const done of closing.splice(0).reverse()) done(); };
  try {
    // Made first, while the press that asked for it still counts as one: a browser starts no sound without.
    const context = new AudioContext({ sampleRate: RATE, latencyHint: 'interactive' });
    closing.push(() => void context.close());
    const ear = new EarWorker();
    closing.push(() => ear.terminate());
    let switching = false;
    const tellBlocked = () => { if (!switching && context.state !== 'closed') onBlocked?.(context.state !== 'running'); };
    const patch = await Patch.open(context, {
      onDeaf, onLost, onRefused, keepsMic,
      onTaking: (taking) => {
        // A system may hold the sound back as the microphone goes and comes.
        if (!taking && context.state !== 'running') void context.resume().catch(() => undefined);
        onTaking?.(taking);
      },
      onChanged: (side) => {
        ear.postMessage({ otherRoom: true } satisfies ToEar);
        if (side === 'mic') ear.postMessage({ anew: true } satisfies ToEar);
      },
      onSwitching: (now) => {
        switching = now;
        tellBlocked();
      },
    });
    closing.push(() => patch.close());

    const response = await fetch(weightsUrl);
    if (!response.ok) throw new Error(`speech.bin: HTTP ${response.status}`);
    const weights = await response.arrayBuffer();
    await new Promise<void>((resolve, reject) => {
      ear.onmessage = () => resolve();
      ear.onerror = () => reject(new Error('the ear did not start'));
      ear.postMessage({ weights } satisfies ToEar, [weights]);
    });
    ear.onmessage = ({ data }: MessageEvent<FromEar>) => { if ('speech' in data) onSpeech(data.speech); };

    await context.audioWorklet.addModule(workletUrl);
    const node = new AudioWorkletNode(context, 'quring-sound', { numberOfInputs: 1, numberOfOutputs: 1, outputChannelCount: [1] });
    let level = { heard: 0, played: 0 };
    const waiting = new Map<number, (played: boolean) => void>();
    const settle = (mark: number, played: boolean) => {
      waiting.get(mark)?.(played);
      waiting.delete(mark);
    };
    closing.push(() => { for (const mark of [...waiting.keys()]) settle(mark, false); });
    node.port.onmessage = ({ data }: MessageEvent<FromWorklet>) => {
      if ('reached' in data) settle(data.reached, true);
      else if ('dropped' in data) data.dropped.forEach((mark) => settle(mark, false));
      else {
        level = { heard: rms(data.heard), played: rms(data.played) };
        onHeard(toPcm(data.heard));
        ear.postMessage(data satisfies ToEar, [data.heard.buffer, data.played.buffer]);
      }
    };
    node.connect(context.destination);
    await patch.into(node);
    // A browser that holds the sound back lets it go at a press; the promise would wait for that. A press inside the
    // app's frame does not come here.
    const allow = () => void context.resume().catch(() => undefined);
    window.addEventListener('pointerdown', allow);
    closing.push(() => window.removeEventListener('pointerdown', allow));
    context.onstatechange = tellBlocked;
    if (context.state !== 'running') {
      onBlocked?.(true);
      allow();
    }

    const loud = () => node.port.postMessage({ volume: gainOf(soundChoice().volume) });
    loud();
    closing.push(onSound(loud));

    let next = 0;
    return {
      play: (pcm) => node.port.postMessage({ sound: pcm }, [pcm]),
      played: () => new Promise((resolve) => {
        if (closing.length === 0) return resolve(false);
        const mark = next++;
        waiting.set(mark, resolve);
        node.port.postMessage({ mark });
      }),
      stop: () => node.port.postMessage({ gain: 0 }),
      resume: () => node.port.postMessage({ gain: 1 }),
      drop: () => node.port.postMessage({ drop: true }),
      mute: (muted) => {
        patch.mute(muted);
        if (!muted) ear.postMessage({ anew: true } satisfies ToEar);
      },
      level: () => level,
      close,
    };
  } catch (e) {
    close();
    throw e;
  }
}
