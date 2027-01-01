// What the speaker is playing comes back into the microphone, and the browser's own echo cancelling leaves some of it. The guard learns,
// band by band, how loud the played sound comes back, takes that much out of what was heard, and says in how many bands something
// louder than that is there. Only loudness is compared, so a delay or a distorting speaker does not throw it off.

const SIZE = 512;
/** Samples one step takes, at 16 kHz. */
export const HOP = SIZE / 2;
const BANDS = 20;
/** Steps a sound is expected to come back within: 256 ms. */
const TAIL = 16;
/** Heard this many times louder than expected, a band holds something of its own. */
const OVER = 4;
const LEARN_FAST = 0.25;
const LEARN_SLOW = 0.02;
/** Steps with sound playing before what was learned is trusted. */
const LEARNING = 90;
const FLOOR = 0.001;
/** The room's own steady noise in a band: the least it holds, of what it holds over some 80 ms, let rise by 3 dB in a second. */
const NOISE_OVER_TIME = 0.2;
const NOISE_RISES = 1.011;

const taper = Float32Array.from({ length: SIZE }, (_, i) => Math.sin((Math.PI * (i + 0.5)) / SIZE));
const cos = Float64Array.from({ length: HOP }, (_, i) => Math.cos((2 * Math.PI * i) / SIZE));
const sin = Float64Array.from({ length: HOP }, (_, i) => Math.sin((2 * Math.PI * i) / SIZE));

// Bands of equal width to the ear, from 80 Hz to 7.9 kHz.
const edges = (() => {
  const mel = (f: number) => 2595 * Math.log10(1 + f / 700);
  const out: number[] = [];
  for (let b = 0; b <= BANDS; b++) {
    const hz = 700 * (10 ** ((mel(80) + ((mel(7900) - mel(80)) * b) / BANDS) / 2595) - 1);
    out.push(Math.max(b ? out[b - 1] + 1 : 0, Math.round((hz / 16_000) * SIZE)));
  }
  return out;
})();
const bandOf = Array.from({ length: HOP + 1 }, (_, k) => {
  let b = 0;
  while (b < BANDS - 1 && k >= edges[b + 1]) b++;
  return b;
});

function fft(re: Float64Array, im: Float64Array, inverse = false): void {
  for (let i = 1, j = 0; i < SIZE; i++) {
    let bit = SIZE >> 1;
    for (; j & bit; bit >>= 1) j ^= bit;
    j ^= bit;
    if (i < j) {
      [re[i], re[j]] = [re[j], re[i]];
      [im[i], im[j]] = [im[j], im[i]];
    }
  }
  for (let len = 2; len <= SIZE; len <<= 1) {
    const step = SIZE / len;
    for (let k = 0; k < len / 2; k++) {
      const c = cos[k * step];
      const s = inverse ? sin[k * step] : -sin[k * step];
      for (let i = k; i < SIZE; i += len) {
        const j = i + len / 2;
        const x = re[j] * c - im[j] * s;
        const y = re[j] * s + im[j] * c;
        re[j] = re[i] - x;
        im[j] = im[i] - y;
        re[i] += x;
        im[i] += y;
      }
    }
  }
}

function power(re: Float64Array, im: Float64Array): Float64Array {
  const out = new Float64Array(BANDS);
  for (let b = 0; b < BANDS; b++) {
    for (let k = edges[b]; k < edges[b + 1]; k++) out[b] += re[k] * re[k] + im[k] * im[k];
    out[b] /= SIZE * SIZE;
  }
  return out;
}

export class EchoGuard {
  private readonly heard = new Float32Array(SIZE);
  private readonly played = new Float32Array(SIZE);
  private readonly out = new Float32Array(SIZE);
  private readonly path = Array.from({ length: BANDS }, () => new Float64Array(TAIL));
  private readonly past = Array.from({ length: BANDS }, () => new Float64Array(TAIL));
  private readonly loud = new Float64Array(BANDS);
  private readonly noise = new Float64Array(BANDS).fill(Infinity);
  private learned = 0;

  /** It has heard enough of what was played to know how that comes back. */
  get knowsRoom(): boolean {
    return this.learned >= LEARNING;
  }

  /** Learns anew, fast, how loud the played sound comes back. */
  forget(): void {
    this.path.forEach((path) => path.fill(0));
    this.learned = 0;
    this.noise.fill(Infinity);
  }

  /**
   * One step of {@link HOP} samples.
   *
   * @returns `sound`, what was heard with the expected echo taken out, one step late; `own`, the share of the bands holding something
   *     louder than the echo
   */
  step(heard: Float32Array, played: Float32Array): { sound: Float32Array; own: number } {
    this.heard.copyWithin(0, HOP);
    this.heard.set(heard, HOP);
    this.played.copyWithin(0, HOP);
    this.played.set(played, HOP);
    const re = new Float64Array(SIZE);
    const im = new Float64Array(SIZE);
    const playedRe = new Float64Array(SIZE);
    const playedIm = new Float64Array(SIZE);
    for (let i = 0; i < SIZE; i++) {
      re[i] = this.heard[i] * taper[i];
      playedRe[i] = this.played[i] * taper[i];
    }
    fft(re, im);
    fft(playedRe, playedIm);
    const now = power(re, im);
    const source = power(playedRe, playedIm);

    let playing = false;
    let own = 0;
    const keep = new Float64Array(BANDS);
    const rate = this.learned < LEARNING ? LEARN_FAST : LEARN_SLOW;
    for (let b = 0; b < BANDS; b++) {
      const past = this.past[b];
      const path = this.path[b];
      past.copyWithin(1, 0);
      past[0] = source[b];
      let echo = 0;
      let norm = 1e-12;
      for (let k = 0; k < TAIL; k++) {
        echo += path[k] * past[k];
        norm += past[k] * past[k];
      }
      if (norm > 1e-11) {
        playing = true;
        for (let k = 0; k < TAIL; k++) path[k] = Math.max(0, path[k] + (rate * (now[b] - echo) * past[k]) / norm);
      }
      // A closed microphone gives nothing at all, which says nothing of the room.
      if (now[b] > 1e-12) {
        this.loud[b] += (this.noise[b] === Infinity ? 1 : NOISE_OVER_TIME) * (now[b] - this.loud[b]);
        this.noise[b] = Math.min(this.noise[b] * NOISE_RISES, this.loud[b]);
      }
      // Steady noise is nobody's own, and cut to the shape of what is played it sounds like speech.
      if (now[b] > OVER * (echo + this.noise[b]) + 1e-9) own++;
      keep[b] = Math.sqrt(Math.max(FLOOR, 1 - (OVER * echo) / (now[b] + 1e-15)));
    }
    if (playing) this.learned++;

    for (let k = 0; k <= HOP; k++) {
      re[k] *= keep[bandOf[k]];
      im[k] *= keep[bandOf[k]];
      if (k > 0 && k < HOP) {
        re[SIZE - k] *= keep[bandOf[k]];
        im[SIZE - k] *= keep[bandOf[k]];
      }
    }
    fft(re, im, true);
    this.out.copyWithin(0, HOP);
    this.out.fill(0, HOP);
    for (let i = 0; i < SIZE; i++) this.out[i] += (re[i] * taper[i]) / SIZE;
    return { sound: this.out.slice(0, HOP), own: own / BANDS };
  }
}
