/**
 * How fast a glide closes in, per second. At 22 a long message (700px) takes about 0.4 s, one line 0.25 s and 20,000px 0.6 s: the time
 * grows with the logarithm of the distance, so a far place needs no limit of its own.
 */
const PULL = 22;
// What was sent is drawn by a later render than the one that asked for the glide.
const WAIT_MS = 150;
// A frame that came late, as the ones that draw the message do, must not turn into a leap: a glide sets out with no more than this much
// of the time that went by, and makes up for the rest on the way.
const FRAME_MS = 25;
// A page that stood still for longer, or was not drawn at all, makes up for no more than this.
const LATE_MS = 100;
// Rounding of the scroll position by the browser.
const SAME_PX = 2;

/** A critically damped spring, solved for the frame's length — the same path at 60 and at 120 frames a second. */
function spring(left: number, speed: number, ms: number): { gone: number; speed: number } {
  const t = ms / 1000;
  const fade = Math.exp(-PULL * t);
  const bend = speed - PULL * left;
  return { gone: left + (bend * t - left) * fade, speed: (speed - PULL * bend * t) * fade };
}

/**
 * How much of the time that is `due` one frame takes: all of it, unless the glide would then go further at once than in the frame before
 * and than a frame of `FRAME_MS` goes where the glide is at its fastest.
 */
function timeOf(due: number, left: number, speed: number, before: number): number {
  const longest = Math.max(before, (FRAME_MS / 1000) * Math.max(speed, (PULL * left) / Math.E));
  let ms = due;
  while (ms > FRAME_MS && spring(left, speed, ms).gone > longest) ms -= 1;
  return Math.max(ms, FRAME_MS);
}

/**
 * Moves `el` to `target`, wherever that goes meanwhile: speed never jumps, so content that arrives on the way bends the movement instead
 * of restarting it.
 *
 * @param target read each frame; no less than 0 and no more than the bottom
 * @param mostMs after this it ends short of a target that keeps running away
 * @param stands called in each frame, after the list was moved
 * @param done called once unless stopped — `arrived` is false when somebody else moved the list up on the way
 * @returns stops it where it is
 */
export function glideTo(el: HTMLElement, target: () => number, mostMs: number, stands: () => void,
  done: (arrived: boolean) => void): () => void {
  let at = el.scrollTop;
  let stood = at;
  let height = el.scrollHeight;
  let view = el.clientHeight;
  let speed = 0;
  let gone = 0;
  // Time that went by and was not moved for yet.
  let behind = 0;
  let last: number | null = null;
  let waited = 0;
  let moved = 0;
  let frame = 0;
  // The browser's scroll anchoring moves the list by itself when the message is drawn, and that is seen as a jerk before the glide.
  const anchor = el.style.overflowAnchor;
  el.style.overflowAnchor = 'none';
  const end = (arrived: boolean) => {
    el.style.overflowAnchor = anchor;
    done(arrived);
  };

  const step = (now: number) => {
    const since = last === null ? 0 : now - last;
    last = now;
    const top = el.scrollTop;
    const to = target();
    if (Math.abs(top - stood) > SAME_PX) {
      // Up, with nothing having changed height: a person, by a way that sends the list no input event.
      if (top < stood && el.scrollHeight === height && el.clientHeight === view && to - top > SAME_PX) return end(false);
      // Older lines were put above, or the content shrank: go on from where the list stands now.
      at = top;
    }
    height = el.scrollHeight;
    view = el.clientHeight;
    const left = to - at;
    if (left < 1) {
      // What stood above it folded: the target came up with everything on the screen, so there is nothing to be seen moving.
      if (left < -1) {
        at = to;
        el.scrollTop = at;
      }
      if (moved > 0 || waited >= WAIT_MS) return end(true);
      waited += Math.min(since, FRAME_MS);
    } else {
      const due = Math.min(since + behind, LATE_MS);
      const ms = due > FRAME_MS && moved > 0 ? timeOf(due, left, speed, gone) : Math.min(due, FRAME_MS);
      behind = due - ms;
      moved += ms;
      if (moved >= mostMs) return end(true);
      ({ gone, speed } = spring(left, speed, ms));
      at += gone;
      el.scrollTop = at;
    }
    stood = el.scrollTop;
    stands();
    frame = requestAnimationFrame(step);
  };
  frame = requestAnimationFrame(step);
  return () => {
    cancelAnimationFrame(frame);
    el.style.overflowAnchor = anchor;
  };
}
