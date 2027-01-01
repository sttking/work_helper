// invariant — the work pane that is closing stays, out of reach, until its motion ends and is then gone; pressed again while it moves it
// turns back from where it stands; a person who asked for less motion, or a pane told to be still, sees it go at once.
import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { foldRail, useFold } from './fold';

let motions: { reverse: ReturnType<typeof vi.fn>; cancel: ReturnType<typeof vi.fn>; onfinish: (() => void) | null }[];
let less = false;

function Pane({ open, still }: { open: boolean; still?: boolean }) {
  const fold = useFold<HTMLDivElement>(open, (el) => ({ target: el, shut: { width: '0px' }, full: { width: '248px' } }), still);
  return fold.shown ? <div ref={fold.ref} inert={!open} data-testid="pane" data-moving={fold.moving} /> : null;
}

beforeEach(() => {
  motions = [];
  less = false;
  vi.stubGlobal('matchMedia', () => ({ matches: less }));
  vi.spyOn(document, 'hidden', 'get').mockReturnValue(false);
  Element.prototype.animate = vi.fn(() => {
    const motion = { reverse: vi.fn(), cancel: vi.fn(), onfinish: null };
    motions.push(motion);
    return motion as unknown as Animation;
  });
});
afterEach(() => {
  cleanup();
  delete (Element.prototype as { animate?: unknown }).animate;
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

test('it stands still when it starts open, and leaves only when the closing motion ends', () => {
  const { rerender } = render(<Pane open />);
  expect(motions).toHaveLength(0);
  rerender(<Pane open={false} />);
  expect(screen.getByTestId('pane').hasAttribute('inert')).toBe(true);
  act(() => motions[0].onfinish?.());
  expect(screen.queryByTestId('pane')).toBeNull();
  rerender(<Pane open />);
  expect(motions).toHaveLength(2);
});

test('opened again while it closes, it turns back and stays', () => {
  const { rerender } = render(<Pane open />);
  rerender(<Pane open={false} />);
  rerender(<Pane open />);
  expect(motions).toHaveLength(1);
  expect(motions[0].reverse).toHaveBeenCalledOnce();
  act(() => motions[0].onfinish?.());
  expect(screen.getByTestId('pane').hasAttribute('inert')).toBe(false);
});

test('with less motion asked for it goes at once', () => {
  less = true;
  const { rerender } = render(<Pane open />);
  rerender(<Pane open={false} />);
  expect(screen.queryByTestId('pane')).toBeNull();
  expect(motions).toHaveLength(0);
});

test('told to be still it goes at once, also out of a motion', () => {
  const { rerender } = render(<Pane open still />);
  rerender(<Pane open={false} still />);
  expect(screen.queryByTestId('pane')).toBeNull();
  rerender(<Pane open />);
  expect(screen.getByTestId('pane').dataset.moving).toBe('true');
  rerender(<Pane open={false} still />);
  expect(motions[0].cancel).toHaveBeenCalledOnce();
  expect(screen.queryByTestId('pane')).toBeNull();
  rerender(<Pane open />);
  expect(motions).toHaveLength(2);
  act(() => motions[1].onfinish?.());
  expect(screen.getByTestId('pane').dataset.moving).toBe('false');
});

describe('the sidebar', () => {
  // invariant — its rows move only while it folds: what is drawn is set at once, the mark that lets the CSS move it stays until the last
  // motion ends, also when it is turned back on the way, and a person who asked for less motion never gets the mark.
  interface Motion { playState: string; finished: Promise<void>; end: (how?: 'cancelled') => void }
  let running: Motion[];
  const motion = (): Motion => {
    let settle: () => void;
    let refuse: (e: Error) => void;
    const m: Motion = {
      playState: 'running',
      finished: new Promise<void>((resolve, reject) => { settle = resolve; refuse = reject; }),
      end: (how) => { m.playState = how ? 'idle' : 'finished'; if (how) refuse(new Error(how)); else settle(); },
    };
    return m;
  };
  const rail = () => Object.assign(document.createElement('aside'), { getAnimations: () => running as unknown as Animation[] });
  const marked = (el: HTMLElement) => 'folding' in el.dataset;

  test('the mark stands from the press until the last motion ends, also when turned back on the way', async () => {
    const el = rail();
    const first = motion();
    foldRail(el, () => { running = [first]; });
    expect(marked(el)).toBe(true);

    const back = motion();
    foldRail(el, () => { first.end('cancelled'); running = [back]; });
    await act(async () => {});
    expect(marked(el)).toBe(true);

    back.end();
    await act(async () => {});
    expect(marked(el)).toBe(false);
  });

  test('with less motion asked for it is drawn at once, unmarked', () => {
    less = true;
    const el = rail();
    const draw = vi.fn(() => { running = []; });
    foldRail(el, draw);
    expect(draw).toHaveBeenCalledOnce();
    expect(marked(el)).toBe(false);
  });
});
