import { cleanup, fireEvent, render } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, beforeAll, expect, test } from 'vitest';
import { keepDraft } from '../session/chat/drafts';
import { answerInstalledApp, lostOnLeaving, unsent, useHoldsUnsent, watchTyping } from './unsent';

// invariant — an installed app goes into a new version by itself only when no page holds text not sent or saved, so a wrong "no" here loses it.
// Rule: SHL-C16, MOB-C5

let ask: () => boolean = () => { throw new Error('the page never registered its answer'); };

beforeAll(() => {
  (window as { quringNative?: unknown }).quringNative = {
    version: '1.0.0',
    update: { onWaiting() {}, restart() {}, unsent: (cb: () => boolean) => { ask = cb; } },
  };
  watchTyping();
  answerInstalledApp();
  delete (window as { quringNative?: unknown }).quringNative;
});
afterEach(cleanup);

test('the phone app is answered as the desktop app is, and one from before it asks is left alone', () => {
  const page = window as { __quringShell?: unknown };
  let phone: () => boolean = () => { throw new Error('the page never registered its answer'); };
  page.__quringShell = { unsent: (cb: () => boolean) => { phone = cb; } };
  answerInstalledApp();
  expect(phone()).toBe(false);
  keepDraft('c-2', '쓰다 만 질문');
  expect(phone()).toBe(true);
  keepDraft('c-2', '');
  page.__quringShell = {};
  expect(answerInstalledApp).not.toThrow();
  delete page.__quringShell;
});

test('text typed into a field holds the page until it is emptied or gone', () => {
  const { getByTestId, unmount } = render(<><textarea data-testid="a" /><input data-testid="b" /></>);
  expect(ask()).toBe(false);
  fireEvent.input(getByTestId('a'), { target: { value: '물어볼 것' } });
  expect(ask()).toBe(true);
  fireEvent.input(getByTestId('a'), { target: { value: '' } });
  expect(ask()).toBe(false);
  fireEvent.input(getByTestId('b'), { target: { value: '이름' } });
  expect(ask()).toBe(true);
  unmount();
  expect(ask()).toBe(false);
});

test('a search or a tick is nothing to lose', () => {
  const { getByTestId } = render(<><input type="search" data-testid="s" /><input type="checkbox" data-testid="c" defaultValue="on" /></>);
  fireEvent.input(getByTestId('s'), { target: { value: '매출' } });
  fireEvent.click(getByTestId('c'));
  expect(ask()).toBe(false);
});

test("a draft left in another conversation holds the page though no field shows it", () => {
  keepDraft('c-1', '쓰다 만 질문');
  expect(ask()).toBe(true);
  keepDraft('c-1', '');
  expect(ask()).toBe(false);
});

test('what a component keeps in its state holds the page while it is there', () => {
  function Files() {
    const [files, setFiles] = useState<string[]>([]);
    useHoldsUnsent(files.length > 0);
    return <button onClick={() => setFiles((f) => (f.length ? [] : ['a.csv']))}>파일</button>;
  }
  const { getByText, unmount } = render(<Files />);
  expect(unsent()).toBe(false);
  fireEvent.click(getByText('파일'));
  expect(unsent()).toBe(true);
  fireEvent.click(getByText('파일'));
  expect(unsent()).toBe(false);
  fireEvent.click(getByText('파일'));
  unmount();
  expect(unsent()).toBe(false);
});

test('only what does not come back is lost by going to another screen', () => {
  function Files({ held }: { held: boolean }) { useHoldsUnsent(held, true); return null; }
  function Talk() { useHoldsUnsent(true); return null; }
  const { getByTestId, rerender } = render(<><Talk /><Files held={false} /><textarea data-testid="kept" data-draft-kept /><textarea data-testid="form" /></>);
  keepDraft('c-1', '쓰다 만 질문');
  fireEvent.input(getByTestId('kept'), { target: { value: '물어볼 것' } });
  expect(lostOnLeaving()).toBe(false);
  fireEvent.input(getByTestId('form'), { target: { value: '설명' } });
  expect(lostOnLeaving()).toBe(true);
  rerender(<><Talk /><Files held /></>);
  expect(lostOnLeaving()).toBe(true);
  rerender(<><Talk /><Files held={false} /></>);
  expect(lostOnLeaving()).toBe(false);
  keepDraft('c-1', '');
});
