// Purpose: incident — 2026-12-29: on a busy screen the first frame was dated before the logo began to be drawn, the logo asked for a circle of
// negative size, and what was drawn with it went from the screen.
import { cleanup, render } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { Orb } from './VoicePanel';

afterEach(() => { cleanup(); vi.unstubAllGlobals(); vi.restoreAllMocks(); });

it('stays within its canvas for a frame dated before the one it follows', () => {
  const points: number[] = [];
  const pen = new Proxy({}, {
    get: (_, name) => (...args: number[]) => { if (name === 'lineTo') points.push(...args); return { addColorStop: () => undefined }; },
    set: () => true,
  });
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(pen as never);
  vi.stubGlobal('matchMedia', () => ({ matches: false, addEventListener: () => undefined, removeEventListener: () => undefined }));
  const frames: FrameRequestCallback[] = [];
  vi.stubGlobal('requestAnimationFrame', (f: FrameRequestCallback) => frames.push(f));
  const { container } = render(<Orb state="listening" level={() => 0.5} />);
  points.length = 0;
  frames[0](performance.now() - 1_000);
  expect(points.length).toBeGreaterThan(2);
  expect(Math.min(...points)).toBeGreaterThan(0);
  expect(Math.max(...points)).toBeLessThan(container.querySelector('canvas')!.width);
});
