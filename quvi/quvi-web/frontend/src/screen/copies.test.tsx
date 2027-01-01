// Purpose: invariant — asked in words, the clipboard gets what the person's own hand could copy there, never a value shown once, and it is told as copied only when it is.
// Rule: QAP-C40
import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { useBubbleMenu } from '../session/chat/bubbleMenu';
import { copy, waitingCopy } from './copies';
import { CopyPress } from './CopyPress';

let clip: string[];
let allows: boolean;
beforeEach(() => {
  [clip, allows] = [[], true];
  vi.stubGlobal('navigator', Object.assign(Object.create(window.navigator), { clipboard: { writeText: (text: string) => (allows ? (clip.push(text), Promise.resolve()) : new Promise(() => undefined)) } }));
});
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

function Said({ text, mine, html }: { text: string; mine?: boolean; html?: string }) {
  const { bubble } = useBubbleMenu(text);
  return <div data-row={text}><div className={mine ? 'message-user' : 'message-agent'}><div className={`${mine ? 'message-user-bubble' : 'message-agent-content'} bubble-touch`} {...bubble}><div className="message-markdown" dangerouslySetInnerHTML={{ __html: html ?? text }} /></div></div></div>;
}
const TABLE = '<table><tr><th>Region</th><th>Sales</th></tr><tr><td>East</td><td>31 </td></tr></table>';
const talk = () => render(
  <main><div className="chat-message-area">
    <Said mine text="How were sales?" /><Said text="**31** in the East" html={`<b>31</b> in the East${TABLE}<div class="message-codeblock"><button>copy</button><pre>select 1\n</pre></div>`} />
    <Said mine text="Copy that" /><Said text="Working on it" />
    <p data-find="off">qk_once_1234</p>
  </div><CopyPress /></main>);

it('copies what was said as its own menu does, a table for a sheet, and code without its button', async () => {
  talk();
  await copy('answer', 'east');
  await copy('question');
  await copy('table');
  await copy('code');
  expect(clip).toEqual(['**31** in the East', 'Copy that', 'Region\tSales\nEast\t31', 'select 1']);
  expect(await copy('answer', 'west')).toEqual({ kind: 'none' });
});

it('takes no words that came with the asking, when it was written there', async () => {
  talk();
  await copy('answer', '', true);
  await copy('question', '', true);
  expect(clip).toEqual(['**31** in the East', 'How were sales?']);
});

it('takes what is marked, and nothing when a value shown once is in it', async () => {
  talk();
  const marks = (el: Element) => window.getSelection()!.selectAllChildren(el);
  marks(document.querySelector('td')!);
  expect(await copy('selection')).toMatchObject({ kind: 'ok' });
  marks(document.querySelector('[data-find="off"]')!);
  expect(await copy('selection')).toEqual({ kind: 'none' });
  marks(document.body);
  expect(await copy('selection')).toEqual({ kind: 'none' });
  expect(clip).toEqual(['East']);
});

it('says that it waits for their press where the browser wants one, and copies on that', async () => {
  talk();
  allows = false;
  let did: Awaited<ReturnType<typeof copy>>;
  await act(async () => { did = await copy('table'); });
  expect(did!).toMatchObject({ kind: 'press', copied: { what: 'table' } });
  allows = true;
  await act(async () => { screen.getByRole('button', { name: /누르면 복사|Press to copy/ }).click(); });
  expect(clip).toEqual(['Region\tSales\nEast\t31']);
  expect([waitingCopy(), screen.queryByTestId('copy-press')]).toEqual([null, null]);
});
