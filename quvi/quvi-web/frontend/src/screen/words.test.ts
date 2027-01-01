// incident 2026-12-29 — asked what the answer on the screen said, the voice had only the names of its buttons and handed the question on.
// boundary — of what is on the page it is told what the person sees, never what they typed or a value that is shown once.
// Rule: QAP-C29
import { afterEach, expect, it } from 'vitest';
import { wordsInView } from './words';

afterEach(() => { document.body.innerHTML = ''; });

const place = (id: string, top: number, height: number) => {
  document.getElementById(id)!.getBoundingClientRect = () => ({ top, bottom: top + height, height, left: 0, right: 100, width: 100 }) as DOMRect;
};

it('tells the words in view line by line, and which the person wrote', () => {
  document.body.innerHTML = `<main><div id="list" style="overflow-y:auto">
    <div id="old"><p>An older answer</p></div>
    <div id="mine" class="message-user">Which sold <b style="display:inline">best</b>?</div>
    <div id="answer"><h3>Orders</h3><table><tr><td>Paper</td><td>40</td></tr></table><p>Paper sold best.</p></div>
    <div id="below"><p>Under the list's edge</p></div></div></main>`;
  place('list', 100, 400);
  place('old', -300, 200);
  place('mine', 120, 40);
  place('answer', 170, 200);
  // Inside the window, and cut off by the list.
  place('below', 510, 100);
  const { text, cut } = wordsInView()!;
  expect(text.split('\n')).toEqual([expect.stringMatching(/: Which sold best\?$/), 'Orders', 'Paper | 40', 'Paper sold best.']);
  expect(cut).toBe(false);
});

it('never tells what is typed, hidden, shown once or told elsewhere', () => {
  document.body.innerHTML = `<main><p>Sign in</p><input value="hunter2"><textarea>half a thought</textarea><div contenteditable="true">a draft</div>
    <p hidden>secret plan</p><p style="display:none">gone</p><div data-find="off">CODE-1234</div><div class="waiting__card">Approve it</div></main>`;
  expect(wordsInView()).toEqual({ text: 'Sign in', cut: false });
  document.body.innerHTML = '<main><p></p></main>';
  expect(wordsInView()).toBeNull();
});

it('tells of what is folded only the line that stands there', () => {
  document.body.innerHTML = `<main><details><summary>Three calls</summary>loose words<ol><li>read the ledger</li></ol></details>
    <details open><summary>Grounds</summary><p>Paper sold best.</p></details></main>`;
  expect(wordsInView()!.text.split('\n')).toEqual(['Three calls', 'Grounds', 'Paper sold best.']);
});

it('says when more is in view than it tells', () => {
  document.body.innerHTML = `<main>${'<p>many words here</p>'.repeat(1_000)}</main>`;
  const { text, cut } = wordsInView()!;
  expect(cut).toBe(true);
  expect(text.length).toBeLessThanOrEqual(4_000);
});
