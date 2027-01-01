import { useEffect, useId, useRef } from 'react';
import { moves } from '../motion';
import { cx } from './cx';

/** What the conversation is doing, as the character shows it. */
export type MascotMood = 'idle' | 'typing' | 'thinking' | 'working' | 'asking' | 'done' | 'failed' | 'asleep';

interface Pose {
  x: number;
  /** Down is positive; past the floor the character is out of sight. */
  y: number;
  /** Lean, degrees. */
  r: number;
  /** Squash: wider and shorter. */
  sq: number;
  lookX: number;
  lookY: number;
  /** 0 open eyes … 1 closed lines. */
  shut: number;
  /** 0 open eyes … 1 smiling arcs. */
  glad: number;
  /** Eyes opened past their rest, 0 … about 0.3. */
  wide: number;
  /** The ear that stands, degrees past where the head's motion throws it. */
  ear1: number;
  /** The ear that hangs; negative lifts it. */
  ear2: number;
  /** The head dropped onto the body. */
  headY: number;
  /** 0 … 1 the eyes turned into two round dots that grow in turn. */
  round: number;
}

const REST: Pose = { x: 0, y: 0, r: 0, sq: 0, lookX: 0, lookY: 0, shut: 0, glad: 0, wide: 0, ear1: 0, ear2: 0, headY: 0, round: 0 };

type Ease = 'io' | 'out' | 'in' | 'back';
type Track = [at: number, value: number, ease?: Ease][];
const EASE: Record<Ease, (u: number) => number> = {
  io: (u) => u * u * (3 - 2 * u),
  out: (u) => 1 - (1 - u) ** 3,
  in: (u) => u ** 3,
  back: (u) => 1 + 2.4 * (u - 1) ** 3 + 1.4 * (u - 1) ** 2,
};
/** The value a track has at `t`: before its first point the first value, after its last the last. */
function at(track: Track, t: number): number {
  let a = track[0];
  if (t <= a[0]) return a[1];
  for (const b of track.slice(1)) {
    if (t <= b[0]) return a[1] + (b[1] - a[1]) * EASE[b[2] ?? 'io']((t - a[0]) / (b[0] - a[0]));
    a = b;
  }
  return a[1];
}
const bell = (t: number, centre: number, width: number) => Math.exp(-(((t - centre) / width) ** 2));
const hop = (t: number, start: number, length: number, height: number) => {
  const u = (t - start) / length;
  return u > 0 && u < 1 ? 4 * height * u * (1 - u) : 0;
};
const press = (t: number, times: number[], k = 0.07) => times.reduce((n, c) => n + k * bell(t, c, 0.08), 0);
const within = (t: number, from: number, to: number) => (t > from && t < to ? 1 : 0);
const TURN = 2 * Math.PI;

/** How deep the floor hides it whole, and how deep only the eyes stay above. */
const HIDDEN = 150, PEEK = 60;

// It comes up from under the floor, leans one way and the other, then hops twice, glad.
function hello(t: number): Pose {
  return {
    ...REST,
    x: at([[0, -30], [0.1, -30], [0.65, 0, 'back']], t),
    y: at([[0, HIDDEN], [0.1, HIDDEN], [0.65, 0, 'back']], t) - hop(t, 2.1, 0.42, 14) - hop(t, 2.6, 0.42, 14),
    r: at([[0.9, 0], [1.15, 10, 'back'], [1.45, 10], [1.7, -8, 'back'], [1.95, -8], [2.1, 0]], t),
    sq: press(t, [0.7, 2.08, 2.56, 3.04]),
    lookX: at([[0.9, 0], [1.15, 4], [1.45, 4], [1.7, -5], [1.95, -5], [2.1, 0]], t),
    glad: within(t, 2.05, 3.2),
  };
}
const HELLO_SECONDS = 3.4;

/** What each mood does, `t` seconds after it began. A mood that lasts repeats its part. */
const ACTS: Record<MascotMood, (t: number) => Pose> = {
  idle: () => REST,
  // Listening: the hanging ear goes up and quivers, the head leans, then two nods.
  typing: (t) => {
    const u = t % 3.6;
    return {
      ...REST,
      r: at([[0.1, 0], [0.5, -9, 'back']], t),
      ear2: at([[0, 0], [0.3, -34, 'back']], t) + within(u, 0.9, 1.7) * 7 * Math.sin((u - 0.9) / 0.8 * 3 * TURN),
      ear1: at([[0, 0], [0.3, 16, 'back']], t),
      lookX: 3, lookY: 4, wide: 0.12,
      headY: at([[2.3, 0], [2.5, 9], [2.72, 0], [2.94, 9], [3.2, 0]], u),
      glad: within(u, 2.3, 3.3),
    };
  },
  // Thinking: slow and still. The head stays leant, the eyes are two round dots far up that grow in turn; now and then
  // it leans the other way.
  thinking: (t) => {
    const u = t % 7;
    const side = at([[0, 1], [3, 1], [3.6, -1], [6.4, -1], [7, 1]], u);
    return { ...REST, r: 12 * side, x: 3 * side, y: -3, sq: -0.015, lookX: 6 * side + 2.5 * Math.sin(t * TURN / 2.6), lookY: -9, round: 1, ear2: -16 };
  },
  // Working: fast and head down. It nods quickly at what is under it while the eyes run along the lines.
  working: (t) => {
    const bob = Math.max(0, Math.sin(t * TURN * 2.5)) ** 2;
    const line = (t * 0.9) % 1;
    return { ...REST, headY: 3 + 8 * bob, y: 2 * bob, sq: 0.03 * bob, lookX: 9 * (line < 0.8 ? line / 0.4 - 1 : 1 - (line - 0.8) / 0.1), lookY: 7, ear1: 8, ear2: 4 };
  },
  // Asking: upright and at the person. Three hops, each higher, then it stands tall, eyes wide, and the hanging ear
  // flips over to stand up.
  asking: (t) => {
    const u = t % 4.4;
    const tall = at([[2.1, 0], [2.4, 1, 'back'], [3.9, 1], [4.3, 0]], u);
    return {
      ...REST,
      y: -hop(u, 0.3, 0.44, 10) - hop(u, 0.86, 0.5, 16) - hop(u, 1.5, 0.56, 24) + at([[0, 0], [0.24, 6], [0.32, 0]], u) - 4 * tall,
      sq: press(u, [0.26, 0.8, 1.43, 2.1], 0.08) - 0.05 * tall,
      ear2: tall * (-140 + 7 * Math.sin((u - 2.4) * TURN * 1.6)), ear1: 10 * tall,
      lookY: -2, wide: 0.1 + 0.15 * tall,
    };
  },
  // Done: it floats up flapping its ears like wings, and comes down.
  done: (t) => {
    const f = at([[0, 0], [0.35, 1], [2.7, 1], [3.1, 0]], t), flap = Math.sin(t * 4 * TURN);
    return {
      ...REST,
      x: -8 * f,
      y: at([[0, 0], [0.25, 8], [0.7, -20, 'out'], [2.6, -20], [3, 4, 'in'], [3.2, 0]], t) + 2.5 * f * flap,
      r: 4 * f * Math.sin(t * TURN * 0.7),
      sq: press(t, [0.25, 3], 0.07),
      ear2: f * (-34 + 26 * flap), ear1: f * (8 - 14 * flap),
      lookY: -3 * f, glad: f,
    };
  },
  // Failed: it ducks under the floor, then only the eyes come up and look about.
  failed: (t) => {
    const u = (t - 1.4) % 6.4;
    const up = t < 1.4 ? 0 : at([[0, 0], [0.45, 1, 'back'], [5.2, 1], [5.6, 0, 'in']], u);
    return {
      ...REST,
      x: -10 * (t < 1.4 ? at([[0.4, 0], [0.8, 1, 'in']], t) : 1),
      y: t < 1.4 ? at([[0.4, 0], [0.8, HIDDEN, 'in']], t) : HIDDEN - (HIDDEN - PEEK) * up,
      r: t < 1.4 ? 0 : at([[0.5, 0], [0.8, 5], [1.3, 5], [1.55, -5], [2.1, -5], [2.4, 0]], u),
      lookX: t < 1.4 ? 0 : at([[0.5, 0], [0.7, 8], [1.2, 8], [1.45, -8], [2, -8], [2.3, 0]], u),
      lookY: -2, shut: 0.2, ear1: 22, ear2: 8,
    };
  },
  // Asleep: nods off, the head drops, it starts awake, shakes its head — and nods off again.
  asleep: (t) => {
    const u = t % 6.4;
    const open = at([[0, 1], [0.7, 0.5], [0.95, 0.8], [1.55, 0.12], [3.12, 0.12], [3.2, 1.25, 'out'], [3.8, 1.05], [4, 1]], u);
    const shake = within(u, 4, 4.8) * 9 * Math.sin((u - 4) / 0.8 * 4 * TURN) * Math.sin((u - 4) / 0.8 * Math.PI);
    return {
      ...REST,
      headY: at([[0, 0], [0.9, 5], [1.2, 3], [2.1, 11], [2.4, 9], [3.1, 22, 'in'], [3.3, -6, 'out'], [3.65, 0]], u),
      x: at([[0, 0], [3.1, -4], [3.3, 1, 'out'], [3.6, 0]], u),
      r: at([[0, 0], [1.2, -3], [3.1, -12, 'in'], [3.3, 4, 'out'], [3.6, 0]], u) + shake,
      sq: press(u, [3.12], 0.09),
      lookY: at([[0, 0], [1, 3], [3.1, 6], [3.25, -3, 'out'], [3.9, 0]], u),
      shut: Math.max(0, 1 - open), wide: Math.max(0, open - 1), ear1: 10 * Math.max(0, 1 - open),
    };
  },
};

/** Where a mood stands when nothing may move. */
const STILL: Record<MascotMood, Pose> = {
  idle: REST,
  typing: { ...REST, r: -9, ear2: -34, ear1: 16, lookX: 3, lookY: 4 },
  thinking: { ...REST, r: 12, x: 3, y: -3, lookX: 6, lookY: -9, round: 1, ear2: -16 },
  working: { ...REST, headY: 5, lookY: 7, ear1: 8, ear2: 4 },
  asking: { ...REST, y: -4, sq: -0.05, wide: 0.25, ear2: -140, ear1: 10, lookY: -2 },
  done: { ...REST, glad: 1 },
  failed: { ...REST, y: PEEK, x: -10, shut: 0.2, ear1: 22, ear2: 8 },
  asleep: { ...REST, r: -8, headY: 10, shut: 1 },
};

const mix = (a: number, b: number, t: number) => a + (b - a) * t;
// One stroke drawn three ways — a standing pill, a flat line, an arc — so an eye turns from one into another without a cut.
const OPEN = [0, -5, 0, 0, 0, 5, 11];
const LINE = [-5, 0, 0, 1, 5, 0, 5];
const ARC = [-9, 4, 0, -10, 9, 4, 6.5];
const DOT = [0, -0.2, 0, 0, 0, 0.2];
/** `round` turns the eye into a dot `size` across. */
function eye(x: number, y: number, shut: number, glad: number, wide: number, round: number, size: number): [string, number] {
  const tall = 1 + 1.6 * wide;
  const p = OPEN.map((open, i) => mix(mix(mix(open * (i === 1 || i === 5 ? tall : 1), DOT[i] ?? size, round), LINE[i], shut), ARC[i], glad));
  return [`M${x + p[0]} ${y + p[1]} Q${x + p[2]} ${y + p[3]} ${x + p[4]} ${y + p[5]}`, p[6]];
}

interface Props {
  mood: MascotMood;
  className?: string;
}

/**
 * The product's character: a white dog with one ear up and one ear hanging. Each mood is a short part it plays; the
 * drawing follows the part a little behind, so a change of mood never cuts — what it was doing flows into what it does
 * next. Decorative: what it shows is always said in words elsewhere on the screen. The size is the screen's to set.
 */
export function Mascot({ mood, className }: Props) {
  const id = useId();
  const svg = useRef<SVGSVGElement>(null);
  const goal = useRef(mood);
  goal.current = mood;

  useEffect(() => {
    const root = svg.current;
    if (!root) return undefined;
    const part = (name: string) => root.querySelector<SVGGElement>(`.mascot-${name}`)!;
    const pet = part('pet'), head = part('head'), face = part('face'), earUp = part('ear-up'), earDown = part('ear-down');
    const eyes = [...root.querySelectorAll<SVGPathElement>('.mascot-eye')];
    const now: Pose = { ...REST, y: HIDDEN, x: -30 };
    const ear = [0, 0], earSpeed = [0, 0];
    let playing = goal.current, began = -1, born = -1, greeting = goal.current === 'idle', aha = -1, last = 0, frame = 0;

    function paint(p: Pose, t: number) {
      const breathe = 0.014 * Math.sin(t * TURN / 3.2);
      const sx = 1 + p.sq - breathe * 0.6, sy = 1 - p.sq + breathe;
      const blink = Math.max(0, 1 - Math.abs((t % 3.4) - 3.2) / 0.09) * (1 - p.glad);
      pet.setAttribute('transform', `translate(${p.x.toFixed(2)} ${p.y.toFixed(2)}) rotate(${(p.r * 0.4).toFixed(2)} 100 192) translate(100 192) scale(${sx.toFixed(4)} ${sy.toFixed(4)}) translate(-100 -192)`);
      head.setAttribute('transform', `translate(0 ${p.headY.toFixed(2)}) rotate(${(p.r * 0.6).toFixed(2)} 100 150)`);
      face.setAttribute('transform', `translate(${p.lookX.toFixed(2)} ${p.lookY.toFixed(2)})`);
      earUp.setAttribute('transform', `rotate(${ear[0].toFixed(2)} 78 66)`);
      earDown.setAttribute('transform', `rotate(${ear[1].toFixed(2)} 158 76)`);
      eyes.forEach((o, i) => {
        const size = 10.8 + 4.6 * Math.sin(t * TURN * 0.9 + i * Math.PI);
        const [d, width] = eye(Number(o.dataset.x), Number(o.dataset.y), Math.max(blink, p.shut), p.glad, p.wide, p.round, size);
        o.setAttribute('d', d);
        o.setAttribute('stroke-width', width.toFixed(2));
      });
    }

    function step(t: number, dt: number) {
      if (born < 0) { born = t; began = t; }
      if (goal.current !== playing) {
        // A thought that ends lands with a small jump.
        if (playing === 'thinking') aha = t;
        playing = goal.current;
        began = t;
        greeting = false;
      }
      const age = t - born;
      if (greeting && age > HELLO_SECONDS) { greeting = false; began = t; }
      const to = greeting ? hello(age) : { ...ACTS[playing](t - began) };
      if (!greeting && age < 0.65) {
        to.x += at([[0, -30], [0.1, -30], [0.65, 0, 'back']], age);
        to.y += at([[0, HIDDEN], [0.1, HIDDEN], [0.65, 0, 'back']], age);
      }
      if (aha >= 0 && t - aha < 0.6) {
        to.y += at([[0, 0], [0.12, 7], [0.3, -13, 'out'], [0.6, 0, 'in']], t - aha);
        to.wide += 0.25 * bell(t - aha, 0.3, 0.15);
      }
      const before = [now.x, now.y, now.r];
      for (const k of Object.keys(now) as (keyof Pose)[]) now[k] += (to[k] - now[k]) * (1 - Math.exp(-dt * (k === 'glad' || k === 'shut' ? 14 : 24)));
      const [vx, vy, vr] = [now.x - before[0], now.y - before[1], now.r - before[2]].map((v) => v / dt);
      // The ears come after the head: its motion throws them, a spring pulls each back to where the part wants it.
      const thrown = [-0.045 * vy - 0.16 * vr, 0.075 * vy - 0.19 * vr - 0.03 * vx];
      const twitch = playing === 'idle' && !greeting ? -14 * Math.max(0, 1 - Math.abs((t % 4.3) - 2.2) / 0.12) : 0;
      const want = [now.ear1 + thrown[0], now.ear2 + thrown[1] + twitch];
      for (const i of [0, 1]) {
        earSpeed[i] += (260 * (Math.max(-170, Math.min(60, want[i])) - ear[i]) - 15 * earSpeed[i]) * dt;
        ear[i] += earSpeed[i] * dt;
      }
      paint(now, t);
    }

    function tick(ms: number) {
      const t = ms / 1000;
      if (moves()) {
        step(t, Math.min(0.05, t - last || 0.016));
      } else {
        // Less motion asked for, or nobody looking: the mood's pose stands still.
        const p = STILL[goal.current];
        ear[0] = p.ear1;
        ear[1] = p.ear2;
        Object.assign(now, p);
        playing = goal.current;
        greeting = false;
        paint(p, 0);
      }
      last = t;
      frame = requestAnimationFrame(tick);
    }
    frame = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(frame);
  }, []);

  return (
    <svg ref={svg} className={cx('mascot', className)} viewBox="0 0 200 200" aria-hidden="true" data-mood={mood}>
      <defs>
        <linearGradient id={`${id}-fur`} x1=".2" y1="0" x2=".8" y2="1">
          <stop className="mascot-light" offset="0" />
          <stop className="mascot-shade" offset="1" />
        </linearGradient>
        <filter id={`${id}-depth`} x="-30%" y="-30%" width="160%" height="160%">
          <feDropShadow className="mascot-depth" dx="-1" dy="3" stdDeviation="4" />
        </filter>
        {/* The floor: what goes under it is out of sight. */}
        <clipPath id={`${id}-floor`}><rect x="-100" y="-200" width="400" height="394" /></clipPath>
      </defs>
      <g clipPath={`url(#${id}-floor)`}>
        <g className="mascot-pet" fill={`url(#${id}-fur)`}>
          <rect x="52" y="146" width="96" height="46" rx="23" />
          <g transform="translate(0 6)">
            <g className="mascot-head">
              <g className="mascot-ear-up"><rect x="34" y="34" width="58" height="38" rx="19" transform="rotate(-24 63 53)" /></g>
              <rect x="38" y="50" width="124" height="112" rx="54" filter={`url(#${id}-depth)`} />
              <g className="mascot-ear-down" filter={`url(#${id}-depth)`}><rect x="142" y="68" width="40" height="76" rx="20" transform="rotate(-10 162 106)" /></g>
              <g transform="translate(4 0)">
                <g className="mascot-face">
                  <path className="mascot-eye" data-x="82" data-y="106" />
                  <path className="mascot-eye" data-x="118" data-y="104" />
                  <ellipse className="mascot-nose" cx="100" cy="127" rx="10" ry="7.5" />
                </g>
              </g>
            </g>
          </g>
        </g>
      </g>
    </svg>
  );
}
