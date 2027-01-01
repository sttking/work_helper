// The sound itself, in the browser's audio thread at 48 kHz: plays what it is given (24 kHz, 16-bit) and hands back, 512 samples at
// 16 kHz at a time, what the microphone heard beside what was played in the same moment. Turning down and stopping happen here, so they
// do not wait for the screen; what was not played yet stays, and playing goes on from the very sample it stopped at.

const RAMP = 1 / (0.02 * 48_000);
// Low-pass at 7 kHz for taking every third sample.
const TAPS = 33;
const lowPass = (() => {
  const taps = Float32Array.from({ length: TAPS }, (_, i) => {
    const x = i - (TAPS - 1) / 2;
    const ideal = x === 0 ? 2 * (7000 / 48_000) : Math.sin(2 * Math.PI * (7000 / 48_000) * x) / (Math.PI * x);
    return ideal * (0.54 - 0.46 * Math.cos((2 * Math.PI * i) / (TAPS - 1)));
  });
  const sum = taps.reduce((a, b) => a + b, 0);
  return taps.map((v) => v / sum);
})();

class ThirdOf {
  constructor() {
    this.past = new Float32Array(TAPS);
    this.at = 0;
    this.phase = 0;
  }

  /** The next 16 kHz sample, or null twice out of three times. */
  push(sample) {
    this.past[this.at] = sample;
    this.at = (this.at + 1) % TAPS;
    this.phase = (this.phase + 1) % 3;
    if (this.phase !== 0) return null;
    let sum = 0;
    for (let i = 0; i < TAPS; i++) sum += lowPass[i] * this.past[(this.at + i) % TAPS];
    return sum;
  }
}

class Sound extends AudioWorkletProcessor {
  constructor() {
    super();
    this.queue = [];
    this.offset = 0;
    this.half = false;
    this.around = [0, 0, 0, 0];
    this.gain = 1;
    this.target = 1;
    // How loud the person wants it. Apart from the gain above, for at 0 the sound still goes on.
    this.volume = 1;
    this.wanted = 1;
    this.heardThird = new ThirdOf();
    this.playedThird = new ThirdOf();
    this.heard = new Float32Array(512);
    this.played = new Float32Array(512);
    this.filled = 0;
    this.port.onmessage = ({ data }) => {
      if (data.sound) this.queue.push(new Int16Array(data.sound));
      // Reached only once all that was given before it has been played.
      else if (data.mark !== undefined) this.queue.push(data.mark);
      else if (data.gain !== undefined) this.target = data.gain;
      else if (data.volume !== undefined) this.wanted = data.volume;
      else if (data.drop) {
        this.port.postMessage({ dropped: this.queue.filter((q) => typeof q === 'number') });
        this.queue = [];
        this.offset = 0;
      }
    };
  }

  /** The next 24 kHz sample, 0 with nothing to play. */
  take() {
    for (;;) {
      const first = this.queue[0];
      if (first === undefined) return 0;
      if (typeof first === 'number') {
        this.port.postMessage({ reached: first });
        this.queue.shift();
      } else if (this.offset < first.length) return first[this.offset++] / 32_768;
      else {
        this.queue.shift();
        this.offset = 0;
      }
    }
  }

  next() {
    if (this.gain !== this.target) {
      const left = this.target - this.gain;
      this.gain = Math.abs(left) <= RAMP ? this.target : this.gain + Math.sign(left) * RAMP;
    }
    if (this.gain === 0) return 0;
    this.half = !this.half;
    const a = this.around;
    if (this.half) {
      a.shift();
      a.push(this.take());
      return a[1] * this.gain;
    }
    return ((9 * (a[1] + a[2]) - a[0] - a[3]) / 16) * this.gain;
  }

  loud() {
    const left = this.wanted - this.volume;
    this.volume = Math.abs(left) <= RAMP ? this.wanted : this.volume + Math.sign(left) * RAMP;
    return this.volume;
  }

  process([input], [output]) {
    const mic = input[0];
    const out = output[0];
    for (let i = 0; i < out.length; i++) {
      // What is played is told as loud as it left, so the echo to expect stays the same share of it.
      out[i] = this.next() * this.loud();
      const heard = this.heardThird.push(mic ? mic[i] : 0);
      const played = this.playedThird.push(out[i]);
      if (heard === null) continue;
      this.heard[this.filled] = heard;
      this.played[this.filled] = played;
      if (++this.filled < 512) continue;
      this.port.postMessage({ heard: this.heard, played: this.played }, [this.heard.buffer, this.played.buffer]);
      this.heard = new Float32Array(512);
      this.played = new Float32Array(512);
      this.filled = 0;
    }
    return true;
  }
}

registerProcessor('quring-sound', Sound);
