import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { SessionTimeout, type SessionTimeoutState } from './SessionTimeout';

afterEach(cleanup);

function draw(state: SessionTimeoutState, onExtend = vi.fn()) {
  return render(<SessionTimeout state={state} secondsLeft={65} idleSeconds={1500} onExtend={onExtend}
    onSignOut={vi.fn()} onDismiss={vi.fn()} onSignInAgain={vi.fn()} />);
}

// Locks: while the warning is up any key but Tab/Shift extends, Tab stays inside it, and focus starts on extend and returns after.
test('the warning takes focus, extends on any key but Tab, and hands focus back when it closes', () => {
  const opener = document.createElement('button');
  document.body.appendChild(opener);
  opener.focus();

  const onExtend = vi.fn();
  const { rerender } = draw('warn', onExtend);
  const extend = screen.getByRole('button', { name: 'Stay signed in' });
  expect(document.activeElement).toBe(extend);
  expect(screen.getByText('1:05')).toBeTruthy();

  fireEvent.keyDown(extend, { key: 'Tab' });
  fireEvent.keyDown(extend, { key: 'Shift' });
  expect(onExtend).not.toHaveBeenCalled();
  expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Close' }));

  fireEvent.keyDown(document.body, { key: 'x' });
  expect(onExtend).toHaveBeenCalledTimes(1);

  rerender(<SessionTimeout state="active" secondsLeft={0} idleSeconds={1500} onExtend={onExtend}
    onSignOut={vi.fn()} onDismiss={vi.fn()} onSignInAgain={vi.fn()} />);
  expect(screen.queryByRole('alertdialog')).toBeNull();
  expect(document.activeElement).toBe(opener);
  fireEvent.keyDown(document.body, { key: 'x' });
  expect(onExtend).toHaveBeenCalledTimes(1);
  opener.remove();
});
