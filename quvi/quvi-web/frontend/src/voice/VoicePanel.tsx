import { useEffect, useLayoutEffect, useRef, type ReactNode } from 'react';
import type { PanelSpot } from './clear';
import { drawOrb, follow, loudness, type OrbState } from './orb';
import type { Captions, Hearing } from './talk';
import './voice.css';

/** So near its end, in px, a text is read at its end. */
const AT_END = 8;
/** The states a sound belongs to; the others turn by themselves, or stand still. */
const SOUNDS = new Set<OrbState>(['listening', 'hearing', 'speaking']);

/** Says in words what the voice does, and what is said while it is heard. */
export function VoicePanel({ words, note, captions, hearing, shown, spot, height, notice, children }: {
  words: string;
  /** What goes on beside that. */
  note?: string;
  captions: Captions;
  hearing: Hearing;
  /** Whether what is said is written. */
  shown: boolean;
  /** Where it stands instead of at the logo, off a card. */
  spot: PanelSpot | null;
  /** The room there is at the logo, in px, where it is less than the panel may take. */
  height?: number;
  /** What the person is to do themselves, above the buttons. */
  notice?: ReactNode;
  children?: ReactNode;
}) {
  const { room, ...style } = spot ?? { maxHeight: height, room: undefined };
  const { unsure, held, before } = hearing;
  const heard = unsure || (captions.person && [before, captions.person].filter(Boolean).join(' '));
  return (
    <div className="voice-panel" data-testid="voice-panel" data-spot={room} style={style}>
      <strong role="status" data-testid="voice-state">{words}</strong>
      {note && <p className="voice-panel__person" data-testid="voice-note">{note}</p>}
      {shown && heard && <Heard text={heard} isUnsure={unsure !== '' && !held} isLast={unsure !== ''} />}
      {shown && captions.model && <p data-testid="voice-caption"><Tail text={captions.model} /></p>}
      {notice}
      <div className="voice-panel__buttons">{children}</div>
    </div>
  );
}

// All of what the person said can be read: the newest words stay in sight until the person scrolls up to earlier ones.
function Heard({ text, isUnsure, isLast }: { text: string; isUnsure: boolean; /** It was said after what the voice said last. */ isLast: boolean }) {
  const el = useRef<HTMLParagraphElement>(null);
  /** Where the text ended before it grew: its place is read then and not from the last scroll event, which may come late. */
  const end = useRef(0);
  const was = useRef('');
  const look = () => {
    const p = el.current!;
    end.current = p.scrollHeight - p.clientHeight;
    p.toggleAttribute('data-above', p.scrollTop > 0);
  };
  useLayoutEffect(() => {
    const p = el.current!;
    if (end.current - p.scrollTop < AT_END || !text.startsWith(was.current)) p.scrollTop = p.scrollHeight;
    was.current = text;
    look();
  }, [text]);
  return (
    <p ref={el} className="voice-panel__person voice-panel__heard" data-testid="voice-heard" data-unsure={isUnsure || undefined} data-last={isLast || undefined}
      onScroll={look}>{text}</p>
  );
}

// The newest words stay in sight: what is too long loses its beginning, not its end.
function Tail({ text }: { text: string }) {
  return <span className="voice-panel__tail"><span>{text}</span></span>;
}

/** A shape that moves with the sound. */
export function Orb({ state, level }: { state: OrbState; level: () => number }) {
  const canvas = useRef<HTMLCanvasElement>(null);
  const read = useRef(level);
  read.current = level;
  const height = useRef(0);
  useEffect(() => {
    const el = canvas.current;
    const g = el?.getContext('2d');
    if (!el || !g) return;
    const scale = window.devicePixelRatio || 1;
    el.width = el.height = (el.clientWidth || 56) * scale;
    const still = window.matchMedia('(prefers-reduced-motion: reduce)');
    let frame = 0;
    let last = performance.now();
    const draw = (now: number) => {
      const target = SOUNDS.has(state) ? loudness(read.current()) : 0;
      // A frame can be dated before the moment that asked for it.
      height.current = follow(height.current, target, Math.max(0, now - last));
      last = now;
      const { color, outlineColor } = getComputedStyle(el);
      // Standing still, the waves are drawn once at a middling height, so that the shape tells the state.
      drawOrb(g, el.width, state, still.matches ? 0.6 : height.current, still.matches ? 0 : now / 1000, color, outlineColor);
      if (!still.matches) frame = requestAnimationFrame(draw);
    };
    const begin = () => {
      cancelAnimationFrame(frame);
      draw(performance.now());
    };
    begin();
    still.addEventListener('change', begin);
    return () => {
      cancelAnimationFrame(frame);
      still.removeEventListener('change', begin);
    };
  }, [state]);
  return <canvas ref={canvas} className={`voice-orb voice-orb--${state}`} aria-hidden="true" data-testid="voice-orb" />;
}
