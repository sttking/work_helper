// Purpose: invariant — what folds is told with how it stands and goes the way that was asked and never the other, one or all in view; the card that waits stays.
// Rule: QAP-C29
import { cleanup, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, expect, it } from 'vitest';
import { SortHeader } from '../components/AdminTable';
import { Folded } from '../components/Folded';
import { VoiceTalk } from '../session/VoiceTalk';
import { act, shownNow } from './hands';

afterEach(cleanup);

function Waiting() {
  const [folded, setFolded] = useState(false);
  return <section className="waiting"><button data-looks="keeps" aria-expanded={!folded} onClick={() => setFolded(!folded)}>Waits</button></section>;
}
const draw = () => render(<main>
  <VoiceTalk talk={{ type: 'voiceTalk', id: 'v', lines: [{ by: 'person', text: 'hello', at: 1 }, { by: 'voice', text: 'the answer', at: 2 }] } as never} />
  <p><Folded text={'long '.repeat(20)} chars={10} rows={1} /></p>
  <details><summary>Steps</summary><p>inside</p></details>
  <button data-looks="keeps">Next</button><button aria-expanded="false" aria-haspopup="menu" data-looks="keeps">Menu</button>
  <button aria-expanded="false">Not marked</button>
  <Waiting />
</main>);
const opens = () => shownNow().items.map(({ open }) => open);
const refOf = (name: string) => shownNow().items.find((i) => i.name.includes(name))!.ref;

it('tells how each stands, and nothing of what does not fold', () => {
  draw();
  expect(opens()).toEqual([false, false, false, undefined, undefined, true]);
  expect(shownNow().items.map(({ name }) => name)).not.toContain('Not marked');
});

it('unfolds one, and asked for it again does not fold it away', async () => {
  draw();
  const press = (value: string) => act({ action: 'press', ref: refOf('Steps'), value });
  expect(await press('open')).toEqual({ ok: true });
  expect(await press('open')).toMatchObject({ ok: false, reason: 'there' });
  expect(document.querySelector('details')!.open).toBe(true);
  expect(await press('closed')).toEqual({ ok: true });
  expect(document.querySelector('details')!.open).toBe(false);
});

it('unfolds and folds away all of them, but never what waits for an answer', async () => {
  draw();
  await act({ action: 'press', ref: refOf('Steps') });
  expect(await act({ action: 'press', ref: 'all', value: 'open' })).toEqual({ ok: true });
  expect(screen.getByText('the answer')).toBeTruthy();
  expect(opens()).toEqual([true, true, true, undefined, undefined, true]);
  expect(await act({ action: 'press', ref: 'all', value: 'open' })).toMatchObject({ ok: false, reason: 'there' });
  expect(await act({ action: 'press', ref: 'all', value: 'closed' })).toEqual({ ok: true });
  expect(opens()).toEqual([false, false, false, undefined, undefined, true]);
  expect(await act({ action: 'press', ref: 'all' })).toMatchObject({ ok: false, reason: 'wrong-action' });
});

it('tells by which column a table is sorted, and which way', () => {
  render(<main><table><thead><tr>
    <SortHeader column="time" sort={{ col: 'time', dir: 'desc' }} onSort={() => {}}>Time</SortHeader>
    <SortHeader column="who" sort={{ col: 'time', dir: 'desc' }} onSort={() => {}}>Who</SortHeader>
  </tr></thead></table></main>);
  expect(shownNow().items.map(({ name, sorted }) => [name, sorted])).toEqual([['Time', 'descending'], ['Who', undefined]]);
});

it('says so when it stays as it was', async () => {
  render(<main><button data-looks="keeps" aria-expanded="false">Stuck</button></main>);
  expect(await act({ action: 'press', ref: refOf('Stuck'), value: 'open' })).toMatchObject({ ok: false, reason: 'stayed' });
});
