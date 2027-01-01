// How likely 32 ms of sound is a person's voice: the 16 kHz half of Silero VAD (MIT, github.com/snakers4/silero-vad), its weights in
// speech.bin in the order read below. Written out here because the model is some two hundred thousand numbers and the general runtime
// for it is 15 MB of WebAssembly, which this console's policy does not run.

/** Samples one step takes, at 16 kHz. */
export const FRAME = 512;
const CONTEXT = 64;
const WINDOW = 256;
const HOP = 128;
const BINS = WINDOW / 2 + 1;
const STEPS = 4;
const HIDDEN = 128;

interface Layer { from: number; to: number; stride: number; weight: Float32Array; bias: Float32Array }

const sigmoid = (x: number) => 1 / (1 + Math.exp(-x));

export class SpeechDetector {
  private readonly layers: Layer[];
  private readonly inputWeight: Float32Array;
  private readonly hiddenWeight: Float32Array;
  private readonly gateBias: Float32Array;
  private readonly outWeight: Float32Array;
  private readonly outBias: number;
  private readonly cos = new Float32Array(BINS * WINDOW);
  private readonly sin = new Float32Array(BINS * WINDOW);
  private hidden = new Float32Array(HIDDEN);
  private cell = new Float32Array(HIDDEN);
  private readonly sound = new Float32Array(CONTEXT + FRAME + CONTEXT);

  /** @param weights speech.bin, little-endian 32-bit floats */
  constructor(weights: ArrayBuffer) {
    const all = new Float32Array(weights);
    let at = 0;
    const take = (n: number) => all.subarray(at, at += n);
    this.layers = [[BINS, 128, 1], [128, 64, 2], [64, 64, 2], [64, HIDDEN, 1]].map(([from, to, stride]) =>
      ({ from, to, stride, weight: take(from * to * 3), bias: take(to) }));
    this.inputWeight = take(4 * HIDDEN * HIDDEN);
    this.hiddenWeight = take(4 * HIDDEN * HIDDEN);
    const bias = Float32Array.from(take(4 * HIDDEN));
    take(4 * HIDDEN).forEach((b, i) => { bias[i] += b; });
    this.gateBias = bias;
    this.outWeight = take(HIDDEN);
    this.outBias = take(1)[0];
    if (at !== all.length) throw new Error('speech.bin is not the model this code reads');
    for (let k = 0; k < BINS; k++) {
      for (let i = 0; i < WINDOW; i++) {
        const hann = 0.5 - 0.5 * Math.cos((2 * Math.PI * i) / WINDOW);
        this.cos[k * WINDOW + i] = hann * Math.cos((2 * Math.PI * k * i) / WINDOW);
        this.sin[k * WINDOW + i] = hann * Math.sin((2 * Math.PI * k * i) / WINDOW);
      }
    }
  }

  /** @param frame the next {@link FRAME} samples, each in [-1, 1]. The answer, in [0, 1], also rests on what came before. */
  next(frame: Float32Array): number {
    const { sound } = this;
    sound.copyWithin(0, FRAME, FRAME + CONTEXT);
    sound.set(frame, CONTEXT);
    const end = CONTEXT + FRAME;
    for (let i = 0; i < CONTEXT; i++) sound[end + i] = sound[end - 2 - i];

    let x = new Float32Array(BINS * STEPS);
    for (let s = 0; s < STEPS; s++) {
      for (let k = 0; k < BINS; k++) {
        let re = 0;
        let im = 0;
        for (let i = 0, w = k * WINDOW, a = s * HOP; i < WINDOW; i++, w++, a++) {
          re += sound[a] * this.cos[w];
          im += sound[a] * this.sin[w];
        }
        x[k * STEPS + s] = Math.hypot(re, im);
      }
    }
    let steps = STEPS;
    for (const layer of this.layers) {
      x = convolve(layer, x, steps);
      steps = Math.ceil(steps / layer.stride);
    }
    return this.remember(x);
  }

  // One step of the LSTM, then the single output.
  private remember(x: Float32Array): number {
    const gates = new Float32Array(4 * HIDDEN);
    for (let g = 0; g < gates.length; g++) {
      let sum = this.gateBias[g];
      for (let i = 0, w = g * HIDDEN; i < HIDDEN; i++, w++) sum += x[i] * this.inputWeight[w] + this.hidden[i] * this.hiddenWeight[w];
      gates[g] = sum;
    }
    const hidden = new Float32Array(HIDDEN);
    const cell = new Float32Array(HIDDEN);
    let out = this.outBias;
    for (let i = 0; i < HIDDEN; i++) {
      cell[i] = sigmoid(gates[HIDDEN + i]) * this.cell[i] + sigmoid(gates[i]) * Math.tanh(gates[2 * HIDDEN + i]);
      hidden[i] = sigmoid(gates[3 * HIDDEN + i]) * Math.tanh(cell[i]);
      out += Math.max(0, hidden[i]) * this.outWeight[i];
    }
    this.hidden = hidden;
    this.cell = cell;
    return sigmoid(out);
  }
}

// A width-3 convolution with one step of padding on each side, then ReLU.
function convolve({ from, to, stride, weight, bias }: Layer, x: Float32Array, steps: number): Float32Array<ArrayBuffer> {
  const outSteps = Math.ceil(steps / stride);
  const out = new Float32Array(to * outSteps);
  for (let o = 0; o < to; o++) {
    for (let s = 0; s < outSteps; s++) {
      let sum = bias[o];
      for (let k = 0; k < 3; k++) {
        const at = s * stride + k - 1;
        if (at < 0 || at >= steps) continue;
        for (let i = 0; i < from; i++) sum += x[i * steps + at] * weight[(o * from + i) * 3 + k];
      }
      out[o * outSteps + s] = Math.max(0, sum);
    }
  }
  return out;
}
