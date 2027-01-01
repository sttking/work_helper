// 긴 녹음을 모델이 받는 크기의 조각으로 자른다. 자르는 것은 이미 들은 표본의 줄이라 조각 사이에 빠지거나 겹치는 표본이 없다.

/** 받아쓰기 모델이 듣는 표본 수(1초). */
export const RATE = 16_000;

const FRAME = RATE / 50; // 20 ms
const frames = (seconds: number) => Math.round((seconds * RATE) / FRAME);

// 조각의 길이는 임의값이되 위가 막혀 있다: 30초의 WAV 는 960,044 바이트라 nginx 의 기본 본문 상한(1 MiB)도 지난다. 짧으면 문맥이 없어 잘못
// 듣고, 길면 끝낸 뒤 마지막 조각을 오래 기다린다.
const MIN = frames(15);
const MAX = frames(30);
/** 쉬었다고 보는 길이. 그 한가운데를 자르므로 말의 앞뒤에 절반씩 남는다. */
const PAUSE = frames(0.4);
/** 쉬지 않고 말할 때 가장 조용한 데를 찾는 폭 — 낱말 사이의 틈. */
const DIP = frames(0.1);

/** 마이크의 표본을 {@link RATE} 로 — 앞 묶음의 끝을 들고 있어 묶음이 바뀌는 자리에 이음매가 없다. */
export class To16k {
  private static readonly PHASES = 160; // 44.1 kHz 의 표본 자리는 1/160 씩 어긋난다
  private readonly step: number;
  private readonly half: number;
  private readonly taps: Float32Array[];
  private held: Float32Array;
  private at: number;

  constructor(rate: number) {
    this.step = rate / RATE;
    this.half = Math.ceil(16 * Math.max(1, this.step));
    const cut = (0.45 * Math.min(rate, RATE)) / rate;
    this.taps = Array.from({ length: To16k.PHASES }, (_, phase) => {
      const taps = Float32Array.from({ length: 2 * this.half }, (__, i) => {
        const x = i - this.half + 1 - phase / To16k.PHASES;
        const ideal = x === 0 ? 2 * cut : Math.sin(2 * Math.PI * cut * x) / (Math.PI * x);
        return ideal * (0.54 + 0.46 * Math.cos((Math.PI * x) / this.half));
      });
      const sum = taps.reduce((a, b) => a + b, 0);
      return taps.map((v) => v / sum);
    });
    this.held = new Float32Array(this.half - 1);
    this.at = this.half - 1;
  }

  push(sound: Float32Array): Int16Array {
    const all = new Float32Array(this.held.length + sound.length);
    all.set(this.held);
    all.set(sound, this.held.length);
    const out: number[] = [];
    for (; ; this.at += this.step) {
      let whole = Math.floor(this.at);
      let phase = Math.round((this.at - whole) * To16k.PHASES);
      if (phase === To16k.PHASES) { whole++; phase = 0; }
      if (whole + this.half >= all.length) break;
      const taps = this.taps[phase];
      let sum = 0;
      for (let i = 0, from = whole - this.half + 1; i < taps.length; i++) sum += taps[i] * all[from + i];
      out.push(Math.round(Math.max(-1, Math.min(1, sum)) * 32_767));
    }
    const drop = Math.max(0, Math.min(all.length, Math.floor(this.at) - this.half + 1));
    this.held = all.slice(drop);
    this.at -= drop;
    return Int16Array.from(out);
  }
}

/** 목소리 크기 0..1. */
export function loudness(sound: Int16Array): number {
  let sum = 0;
  for (const v of sound) sum += (v / 32_768) ** 2;
  return sound.length === 0 ? 0 : Math.sqrt(sum / sound.length);
}

/** 회의에서 남겨 두는 가장 긴 침묵(임의값) — 숨 고르는 틈보다 길고, 모델이 앞뒤의 말을 빠뜨리기 시작한 1초보다 짧다. */
export const BREATH = 0.7;
/** 이만큼 아무도 말하지 않으면 조각을 내준다(임의값) — 끝난 말이 글이 되기를 오래 기다리지 않는다. */
const WAIT = frames(4);
/** 방의 소음을 재는 폭. 조각이 바뀌어도 이어 잰다. */
const ROOM = frames(30);
/** 이만큼은 소리가 나야 말이 있었다고 본다 — 딸깍 소리에 자르지 않는다. */
const SAID = frames(0.1);

/** 한 조각에서 소리가 난 곳 — 첫 소리가 녹음의 시작에서 몇 ms 뒤인지, 난 시간을 모두 더한 것, 조각이 덮는 시간(줄인 침묵까지). */
export interface Sounding { from: number; ms: number; span: number }

/**
 * 들리는 소리를 받아 조각이 찰 때마다 내준다 — 15초가 지난 뒤 처음 쉬는 데서, 30초까지 쉬지 않으면 그 사이 가장 조용한 데서.
 * {@code breath} 초를 주면 그보다 긴 침묵은 그 길이로 줄여 다음 말을 앞말에 이어 붙인다. 모델은 조각의 첫머리에서 두 사람이 겹쳐 말하면
 * 한 사람의 말만 적고, 앞말이 있으면 대개 둘 다 적는다. 침묵이 {@link WAIT} 만큼 가거나 방이 시끄러워 침묵인지 분명하지 않으면 거기서 자른다.
 */
export class PieceCutter {
  private held = new Int16Array(MAX * FRAME);
  private filled = 0;
  private loud: number[] = [];
  private quiet = 0;
  private room: number[] = [];
  private still = 0;
  private sounds: boolean[] = [];
  /** 들고 있는 폭마다, 녹음의 몇 번째 폭인지 — 침묵을 줄여도 시각이 맞는다. */
  private when: number[] = [];
  private heard = 0;

  constructor(private readonly onPiece: (sound: Int16Array, sounding: Sounding) => void, private readonly breath = 0) {}

  push(sound: Int16Array): void {
    for (let from = 0; from < sound.length;) {
      const take = Math.min(sound.length - from, (this.loud.length + 1) * FRAME - this.filled);
      this.held.set(sound.subarray(from, from + take), this.filled);
      this.filled += take;
      from += take;
      if (this.filled < (this.loud.length + 1) * FRAME) break;
      const loud = loudness(this.held.subarray(this.filled - FRAME, this.filled));
      this.loud.push(loud);
      this.sounds.push(loud > this.stillness(loud));
      this.when.push(this.heard++);
      const at = this.cutAt();
      if (at > 0) this.cut(at);
    }
  }

  /** 들고 있는 소리가 녹음의 시작에서 몇 ms 뒤에 시작하는지. */
  get from(): number {
    return (this.when[0] ?? this.heard) * 20;
  }

  /** 끝났다 — 남은 소리가 마지막 조각이다. */
  end(): void {
    if (this.filled > 0) this.onPiece(this.held.slice(0, this.filled), this.sounding(this.sounds.length));
    this.filled = 0;
    this.loud = [];
    this.sounds = [];
    this.when = [];
    this.heard = 0;
  }

  private cutAt(): number {
    const rest = this.rest();
    if (rest > 0) return rest;
    const n = this.loud.length;
    if (n < MIN) return 0;
    // 1초마다 다시 잰다 — 표본마다 줄을 세우지 않는다.
    if ((n - MIN) % frames(1) === 0) this.quiet = this.quietness();
    if (this.loud.slice(-PAUSE).every((v) => v <= this.quiet)) return n - PAUSE / 2;
    if (n < MAX) return 0;
    let best = MIN;
    let least = Infinity;
    for (let at = MIN; at + DIP <= n; at++) {
      let sum = 0;
      for (let i = at; i < at + DIP; i++) sum += this.loud[i];
      if (sum < least) { least = sum; best = at + Math.floor(DIP / 2); }
    }
    return best;
  }

  /** 말이 끊긴 자리 — 자를 곳을 주거나, 침묵 한 폭을 빼고 0을 준다. 다음 말의 여린 첫소리가 남도록 침묵의 가운데에서 뺀다. */
  private rest(): number {
    const breath = frames(this.breath);
    const n = this.loud.length;
    if (breath === 0 || n <= breath || this.sounds.slice(-breath).includes(true)) return 0;
    const spoke = this.sounds.filter(Boolean).length >= SAID;
    const at = spoke ? n - Math.floor(breath / 2) : 0;
    const silent = !this.sounds[at] && this.loud[at] <= this.still * 0.6;
    if (spoke && (!silent || this.heard - 1 - this.when[this.sounds.lastIndexOf(true)] >= WAIT)) return at;
    if (silent) {
      this.held.copyWithin(at * FRAME, (at + 1) * FRAME, this.filled);
      this.filled -= FRAME;
      for (const each of [this.loud, this.sounds, this.when]) each.splice(at, 1);
    }
    return 0;
  }

  /** 이 조각에서 조용하다고 볼 크기 — 방의 소음 위로 조금까지. 절대값은 말이 없는 조각에서도 쉬는 데를 찾게 한다. */
  private quietness(): number {
    const sorted = [...this.loud].sort((a, b) => a - b);
    const low = sorted[Math.floor(sorted.length * 0.1)];
    const high = sorted[Math.floor(sorted.length * 0.9)];
    return Math.max(0.003, low + 0.15 * (high - low));
  }

  /** 소리가 났다고 볼 크기 — 방의 소음의 몇 배. 큰 목소리가 아니라 소음에 맞춰야 멀리서 작게 한 말도 소리로 센다. */
  private stillness(loud: number): number {
    this.room.push(loud);
    if (this.room.length > ROOM) this.room.shift();
    if (this.still === 0 || this.heard % frames(0.5) === 0) {
      const low = [...this.room].sort((a, b) => a - b)[Math.floor(this.room.length * 0.1)];
      this.still = Math.min(0.03, Math.max(0.002, 2.5 * low));
    }
    return this.still;
  }

  private sounding(end: number): Sounding {
    const sounds = this.sounds.slice(0, end);
    const first = sounds.indexOf(true);
    return {
      from: (this.when[Math.max(0, first)] ?? this.heard) * 20,
      ms: sounds.filter(Boolean).length * 20,
      span: end === 0 ? 0 : (this.when[end - 1] + 1 - this.when[0]) * 20,
    };
  }

  private cut(at: number): void {
    const end = at * FRAME;
    this.onPiece(this.held.slice(0, end), this.sounding(at));
    this.held.copyWithin(0, end, this.filled);
    this.filled -= end;
    this.loud = this.loud.slice(at);
    this.sounds = this.sounds.slice(at);
    this.when = this.when.slice(at);
  }
}

const HEAD = 44;

function head(bytes: number): ArrayBuffer {
  const view = new DataView(new ArrayBuffer(HEAD));
  const word = (at: number, text: string) => [...text].forEach((c, i) => view.setUint8(at + i, c.charCodeAt(0)));
  word(0, 'RIFF');
  view.setUint32(4, HEAD - 8 + bytes, true);
  word(8, 'WAVEfmt ');
  view.setUint32(16, 16, true);
  view.setUint16(20, 1, true); // PCM
  view.setUint16(22, 1, true); // mono
  view.setUint32(24, RATE, true);
  view.setUint32(28, RATE * 2, true);
  view.setUint16(32, 2, true);
  view.setUint16(34, 16, true);
  word(36, 'data');
  view.setUint32(40, bytes, true);
  return view.buffer;
}

export function wav(sound: Int16Array): Blob {
  return new Blob([head(sound.length * 2), sound.slice().buffer], { type: 'audio/wav' });
}
