// What the voice is doing, as a shape that moves. Only two things move it: the sound itself - what is played while it speaks, what the
// microphone hears while it listens - and work that takes time. No sound, no movement, so a gap is seen as one.

export type OrbState = 'opening' | 'listening' | 'hearing' | 'thinking' | 'next' | 'speaking' | 'muted' | 'blocked';

const ATTACK_MS = 80;
const RELEASE_MS = 180;
/** Loudness that moves it at all, and loudness that moves it fully, in dB of full scale. */
const FLOOR_DB = -50;
const FULL_DB = -14;

/** 0 to 1 from the root mean square of a stretch of sound. */
export function loudness(rms: number): number {
  if (rms <= 0) return 0;
  return Math.max(0, Math.min(1, (20 * Math.log10(rms) - FLOOR_DB) / (FULL_DB - FLOOR_DB)));
}

/** Rises quickly and sinks slowly, like a meter. */
export function follow(level: number, target: number, ms: number): number {
  const next = level + (target - level) * (1 - Math.exp(-ms / (target > level ? ATTACK_MS : RELEASE_MS)));
  // Comes to rest instead of creeping on: in silence nothing moves.
  return Math.abs(target - next) < 0.004 ? target : next;
}

const TURN = 2 * Math.PI;

/**
 * One picture: a ring, open, while it is the person's turn, and a drop, full, while it is the voice's. The outline waves with `level`, so
 * that at 0 it stands still whatever `seconds` is, but for the work that takes time. The state is told by the shape alone, never by the colour.
 */
export function drawOrb(g: CanvasRenderingContext2D, size: number, state: OrbState, level: number, seconds: number, colour: string, mark: string): void {
  const m = size / 2;
  const r = size * 0.31;
  const u = size * 0.094;
  g.globalCompositeOperation = 'source-over';
  g.globalAlpha = 1;
  g.clearRect(0, 0, size, size);
  g.lineCap = g.lineJoin = 'round';
  g.strokeStyle = colour;
  // Lit from the upper left. Light is white in every theme: `mark` is dark in some.
  const body = g.createRadialGradient(size * 0.36, size * 0.28, 0, size * 0.36, size * 0.28, size * 0.5);
  body.addColorStop(0, `color-mix(in srgb, white 42%, ${colour})`);
  body.addColorStop(1, colour);
  g.fillStyle = body;

  const circle = (radius: number) => { g.moveTo(m + radius, m); g.arc(m, m, radius, 0, TURN); g.closePath(); };
  const wavy = (radius: number, height: number, turned: number) => {
    const points = 72;
    for (let i = 0; i < points; i++) {
      const a = (i / points) * TURN;
      const out = radius * (1 + height * (0.55 * Math.sin(2 * a + turned) + 0.45 * Math.sin(3 * a - turned * 1.3 + 1) + 0.18 * Math.sin(5 * a + turned * 1.9)));
      if (i === 0) g.moveTo(m + Math.cos(a) * out, m + Math.sin(a) * out);
      else g.lineTo(m + Math.cos(a) * out, m + Math.sin(a) * out);
    }
    g.closePath();
  };
  const ring = (width: number) => { g.lineWidth = width; g.beginPath(); circle(r - width / 2); g.stroke(); };
  // The struck-out line, with a gap beside it so that it is told from what it crosses. `ground`: what lies under it, null for nothing.
  const strike = (reach: number, width: number, ground: string | null) => {
    const line = () => { g.beginPath(); g.moveTo(m - reach, m - reach); g.lineTo(m + reach, m + reach); g.stroke(); };
    const own = g.strokeStyle;
    g.lineWidth = width * 2.1;
    if (ground === null) g.globalCompositeOperation = 'destination-out';
    else g.strokeStyle = ground;
    line();
    g.globalCompositeOperation = 'source-over';
    g.strokeStyle = own;
    g.lineWidth = width;
    line();
  };

  switch (state) {
    case 'opening':
      g.globalAlpha = 0.35;
      ring(size * 0.025);
      g.globalAlpha = 1;
      g.beginPath();
      circle(r * (0.42 + 0.14 * Math.sin(seconds * 2.6)));
      g.fill();
      break;
    case 'listening':
    case 'hearing': {
      // A sound that is not taken for speech moves it a little.
      const l = state === 'hearing' ? level : level * 0.25;
      if (state === 'hearing') {
        g.globalAlpha = 0.2;
        g.beginPath();
        wavy(r * (1 + l * 0.32), l * 0.12, -seconds * 2.4);
        circle(r);
        g.fill('evenodd');
        g.globalAlpha = 1;
      }
      g.beginPath();
      circle(r);
      wavy(r * (0.7 - l * 0.28), l * 0.3, seconds * 3.2);
      g.fill('evenodd');
      break;
    }
    case 'thinking':
    case 'next':
      g.beginPath();
      wavy(r * 0.86, 0.2, seconds * 1.7);
      g.fill();
      break;
    case 'speaking':
      g.globalAlpha = 0.22;
      g.beginPath();
      wavy(r * (0.94 + level * 0.32), level * 0.15, seconds * 2.1 + 2);
      g.fill();
      g.globalAlpha = 1;
      g.beginPath();
      wavy(r * (0.94 + level * 0.12), level * 0.19, seconds * 3.4);
      g.fill();
      break;
    case 'muted':
      ring(size * 0.035);
      g.fillStyle = colour;
      g.lineWidth = size * 0.032;
      g.beginPath();
      g.roundRect(m - u * 0.5, m - u * 1.5, u, u * 1.8, u * 0.5);
      g.fill();
      g.beginPath();
      g.arc(m, m - u * 0.2, u * 1.05, 0.15, Math.PI - 0.15);
      g.moveTo(m, m + u * 0.9);
      g.lineTo(m, m + u * 1.5);
      g.stroke();
      strike(u * 1.4, size * 0.03, null);
      break;
    case 'blocked':
      g.beginPath();
      circle(r);
      g.fill();
      g.strokeStyle = g.fillStyle = mark;
      g.lineWidth = size * 0.03;
      g.beginPath();
      g.moveTo(m - u * 1.5, m - u * 0.5);
      g.lineTo(m - u * 0.8, m - u * 0.5);
      g.lineTo(m + u * 0.1, m - u * 1.3);
      g.lineTo(m + u * 0.1, m + u * 1.3);
      g.lineTo(m - u * 0.8, m + u * 0.5);
      g.lineTo(m - u * 1.5, m + u * 0.5);
      g.closePath();
      g.fill();
      g.stroke();
      g.beginPath();
      g.arc(m + u * 0.2, m, u * 1.15, -0.75, 0.75);
      g.stroke();
      strike(u * 1.52, size * 0.032, colour);
      break;
  }
}
