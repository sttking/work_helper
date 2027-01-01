// Purpose: invariant — under an open dialog or menu Ctrl+W of the desktop app closes nothing, on a screen without a conversation too:
// the console takes the key, so the app leaves the window. With none open the key is left to the window.
// Rule: SHL-C34
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { Menu } from '../../components/Menu';
import { Modal } from '../../components/Modal';
import { CLOSE_TAB, keepWindowUnderDialog } from './closeTabKey';

keepWindowUnderDialog();
afterEach(cleanup);

/** True: the console took it, so the app closes no window. */
const ctrlW = () => !fireEvent(window, new Event(CLOSE_TAB, { cancelable: true }));

test('a dialog keeps the window, and once it is closed the key is the window\'s again', () => {
  const dialog = (open: boolean) => <Modal open={open} onClose={() => {}} title="Name"><input /></Modal>;
  const { rerender } = render(dialog(true));
  expect(ctrlW()).toBe(true);
  expect(screen.getByRole('dialog')).toBeTruthy();
  rerender(dialog(false));
  expect(ctrlW()).toBe(false);
});

test('a menu keeps the window only while it is open', () => {
  render(<Menu label="More" items={[{ label: 'Rename', onSelect: () => {} }]} />);
  expect(ctrlW()).toBe(false);
  fireEvent.click(screen.getByText('More'));
  expect(ctrlW()).toBe(true);
});

test('a dialog that is only hidden counts when it is shown, and the find box of an editor never does', () => {
  const page = (hidden: boolean) => <><div role="dialog" hidden={hidden} /><div role="dialog" className="editor-widget find-widget" /></>;
  const { rerender } = render(page(true));
  expect(ctrlW()).toBe(false);
  rerender(page(false));
  expect(ctrlW()).toBe(true);
});
