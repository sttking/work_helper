import { act, render } from '@testing-library/react';
import { useRef } from 'react';
import { afterEach, expect, test, vi } from 'vitest';
import { useUnderComposer } from './underComposer';

// invariant — the conversation runs behind everything that stands below it, so its last words can always be scrolled clear of
// it: the room kept free is the whole height below the message area, and it changes with what stands there.

const BODY_BOTTOM = 800;

function Pane({ card }: { card: boolean }) {
  const body = useRef<HTMLDivElement>(null);
  const area = useRef<HTMLDivElement>(null);
  useUnderComposer(body, area);
  return (
    <div ref={body} data-testid="body">
      <div ref={area} />
      {card && <div data-top="500" />}
      <div data-top="700" />
    </div>
  );
}

afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); });

test('keeps free the height of what stands below, and follows it as a card comes and goes', async () => {
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.spyOn(HTMLElement.prototype, 'offsetHeight', 'get').mockReturnValue(100);
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(function (this: HTMLElement) {
    return { top: Number(this.dataset.top ?? 0), bottom: BODY_BOTTOM } as DOMRect;
  });
  const { getByTestId, rerender } = render(<Pane card={false} />);
  const free = () => getByTestId('body').style.getPropertyValue('--chat-under');
  const frame = () => act(() => new Promise<void>((done) => { setTimeout(done, 50); }));
  expect(free()).toBe('100px');
  rerender(<Pane card />);
  await frame();
  expect(free()).toBe('300px');
  rerender(<Pane card={false} />);
  await frame();
  expect(free()).toBe('100px');
});
