import { gainOf, listDevices, onSound, playThrough, soundChoice } from './devices';
import type { openModel as OpenModel } from './model';
import { toneWords, type Tone } from './tones';
import { VoiceError } from './why';

// Lets a person hear a voice before they talk with it: the voice model itself says a sentence, on a connection of its own.

const RATE = 24_000;
const TONES = [523, 659, 784];
// The words stand here and not in what the model is told: there it answered them now and then, or said them twice.
const sayOnly = (words: string) =>
  `You are heard once, as a sample of a voice. When you are told to begin, say these words and no others, one time, then stop: "${words}"`;

export class Samples {
  private out: { context: AudioContext; volume: GainNode; close: () => void } | null = null;
  /** What was said once is not asked for again. */
  private readonly kept = new Map<string, ArrayBuffer[]>();
  /** The speaker picked is in use; until then the sound would begin in another. */
  private routed = Promise.resolve();
  private stopNow: (() => void) | null = null;

  constructor(private readonly openModel: typeof OpenModel) {}

  /** As loud as the voice, and out of the same speaker. */
  private open(): { context: AudioContext; volume: GainNode } {
    if (!this.out) {
      const context = new AudioContext({ sampleRate: RATE });
      const volume = context.createGain();
      volume.connect(context.destination);
      let picked = '';
      let used = '';
      // One change after the other, each by what is picked and there when its turn comes.
      const route = () => {
        this.routed = this.routed.then(async () => {
          const { speaker } = soundChoice();
          const isThere = speaker !== '' && await listDevices().then(({ speakers }) => speakers.some((d) => d.id === speaker), () => true);
          const meant = isThere ? speaker : '';
          if (meant === used || this.out?.context !== context) return;
          used = await playThrough(context, meant).then(() => meant, () => playThrough(context, '').then(() => ''));
        }).catch(() => undefined);
      };
      const follow = () => {
        const now = soundChoice();
        volume.gain.value = gainOf(now.volume);
        if (now.speaker === picked) return;
        picked = now.speaker;
        route();
      };
      const unfollow = onSound(follow);
      const devices = navigator.mediaDevices;
      devices?.addEventListener?.('devicechange', route);
      this.out = { context, volume, close: () => {
        unfollow();
        devices?.removeEventListener?.('devicechange', route);
        void context.close();
      } };
      follow();
    }
    void this.out.context.resume();
    return this.out;
  }

  /** Three rising tones: enough to know which speaker it is and how loud. */
  async chime(): Promise<void> {
    this.stop();
    const { context, volume } = this.open();
    await this.routed;
    if (this.out?.context !== context) return;
    TONES.forEach((hz, i) => {
      const at = context.currentTime + 0.05 + i * 0.18;
      const tone = context.createOscillator();
      const shape = context.createGain();
      tone.frequency.value = hz;
      shape.gain.setValueAtTime(0, at);
      shape.gain.linearRampToValueAtTime(0.3, at + 0.02);
      shape.gain.linearRampToValueAtTime(0, at + 0.3);
      tone.connect(shape).connect(volume);
      tone.start(at);
      tone.stop(at + 0.32);
    });
  }

  /** Resolves once it has been heard, or was stopped for another. */
  async play(voice: string, tone: Tone, words: string): Promise<void> {
    this.stop();
    // Made while the press still counts as one: a browser starts no sound without.
    const { context, volume } = this.open();
    let stopped = false;
    const playing = new Set<AudioBufferSourceNode>();
    let close = () => {};
    let done = () => {};
    const over = new Promise<void>((resolve) => { done = resolve; });
    this.stopNow = () => {
      stopped = true;
      playing.forEach((p) => p.stop());
      close();
      done();
    };
    let at = 0;
    let whole = false;
    const add = (pcm: ArrayBuffer) => {
      if (stopped || pcm.byteLength < 2) return;
      const sound = Float32Array.from(new Int16Array(pcm), (v) => v / 32_768);
      const buffer = context.createBuffer(1, sound.length, RATE);
      buffer.copyToChannel(sound, 0);
      const source = context.createBufferSource();
      source.buffer = buffer;
      source.connect(volume);
      source.onended = () => {
        playing.delete(source);
        if (whole && playing.size === 0) done();
      };
      playing.add(source);
      at = Math.max(at, context.currentTime + 0.05);
      source.start(at);
      at += buffer.duration;
    };
    const how = `${voice} ${tone}`;
    const kept = this.kept.get(how);
    if (kept) {
      whole = true;
      kept.forEach(add);
      return over;
    }
    const got: ArrayBuffer[] = [];
    let failed = '';
    const model = await this.openModel({ instructions: toneWords(tone) + sayOnly(words), tools: [], voice }, {
      onSound: (pcm) => {
        got.push(pcm);
        add(pcm);
      },
      onInterrupted: () => undefined,
      onToolCall: () => undefined,
      onTurnEnd: () => {
        whole = true;
        if (got.length > 0) this.kept.set(how, got);
        close();
        if (playing.size === 0) done();
      },
      onClosed: (reason) => {
        if (whole || stopped) return;
        failed = reason;
        done();
      },
    });
    close = model.close;
    if (stopped) model.close();
    else model.tell('Begin.');
    await over;
    if (failed) throw new VoiceError(failed);
  }

  stop(): void {
    this.stopNow?.();
    this.stopNow = null;
  }

  close(): void {
    this.stop();
    this.out?.close();
    this.out = null;
  }
}
