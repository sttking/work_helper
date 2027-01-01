import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { createRef, useState } from 'react';
import { afterEach, beforeAll, beforeEach, expect, test, vi } from 'vitest';
import markedSource from '@vendor/shared-js/vendor/marked.min.js?raw';
import type { Person } from '../../messages/api';
import { renderMarkdown } from '../answer/markdown-renderer';
import { QuestionEditor } from '../QuestionEdit';
import type { Member } from '../types';
import { linkify } from './linkify';
import { personTag, plainTags, sameWords, splitTags, TagLabels, Viewer } from './personTags';
import { QuestionInput } from './QuestionInput';
import { waitingRow } from './steer-queue';
import { tagQuery } from './usePeopleOffer';

// invariant — whatever alias a person is found by, the message carries the account id; the box and the conversation show the name.
// Rule: MSG-I24

const KIM = { id: 'garam@acme.example', name: '김가람', also: ['garam-dev'] };
const SOL = { id: 'sol@acme.example', name: '이솔' };
const SOL2 = { id: 'sol2@acme.example', name: '이솔' };
const JOHN = { id: 'john@acme.example', name: 'John' };
const PEOPLE: Person[] = [KIM, SOL, SOL2, JOHN];

// The vendor script is a UMD that stands `marked` on the global.
beforeAll(() => { (0, eval)(markedSource); });

beforeEach(() => {
  vi.useFakeTimers();
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    const q = decodeURIComponent(/people\?q=(.*)$/.exec(url)?.[1] ?? '');
    return Response.json({ people: PEOPLE.filter((p) => [p.name, p.id, ...(p.also ?? [])].some((a) => a.includes(q))) });
  }));
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

function Harness({ onSend, members = [], whole }: { onSend: (text?: string) => void; members?: Member[]; whole?: boolean }) {
  const [text, setText] = useState('');
  return (
    <QuestionInput text={text} setText={setText} onSend={(sent) => { onSend(sent); setText(''); }} empty members={members} running={false} stopping={false}
      onStop={() => undefined} canAttach={false} attached={[]} uploading={[]} onAttach={() => undefined} onDetach={() => undefined}
      inputRef={createRef()} submitRef={createRef()} room={whole === undefined ? undefined : { hint: '', whole }} />
  );
}

const box = () => screen.getByRole('textbox') as HTMLTextAreaElement;
async function type(value: string) {
  fireEvent.change(box(), { target: { value, selectionStart: value.length } });
  await act(async () => { await vi.advanceTimersByTimeAsync(200); });
}

test.each(['김가', 'garam', 'garam@acme.example', 'garam-d', 'GARAM-DEV'])('@%s finds the person and sends their account', async (typed) => {
  const onSend = vi.fn();
  render(<Harness onSend={onSend} />);
  await type(`안녕 @${typed}`);
  expect(screen.getAllByRole('option')).toHaveLength(1);
  expect(screen.getByRole('option').textContent).toContain('garam@acme.example · garam-dev');
  fireEvent.keyDown(box(), { key: 'Enter' });
  expect(box().value).toBe('안녕 @김가람 ');
  await type('안녕 @김가람에게 물어봐');
  fireEvent.keyDown(box(), { key: 'Enter' });
  expect(onSend).toHaveBeenCalledWith('안녕 [@김가람](person:garam@acme.example)에게 물어봐');
});

test('two people of one name stand apart in the box, and each tag keeps its own account', async () => {
  const onSend = vi.fn();
  render(<Harness onSend={onSend} />);
  await type('@이솔');
  fireEvent.keyDown(box(), { key: 'Enter' });
  await type(`${box().value}@이솔`);
  fireEvent.keyDown(box(), { key: 'ArrowDown' });
  fireEvent.keyDown(box(), { key: 'Enter' });
  expect(box().value).toBe('@이솔 @이솔(sol2) ');
  fireEvent.keyDown(box(), { key: 'Enter' });
  expect(onSend).toHaveBeenCalledWith('[@이솔](person:sol@acme.example) [@이솔](person:sol2@acme.example) ');
});

test('a name whose letters were changed is no longer a tag', async () => {
  const onSend = vi.fn();
  render(<Harness onSend={onSend} />);
  await type('@김가람');
  fireEvent.keyDown(box(), { key: 'Enter' });
  await type('@김가');
  fireEvent.keyDown(box(), { key: 'Escape' });
  fireEvent.keyDown(box(), { key: 'Enter' });
  expect(onSend).toHaveBeenCalledWith('@김가');
});

test.each([['@이솔', '@이솔 확인'], ['@john', '@John Smith 확인'], ['@john', '@Johnny 확인']])('after %s was picked and sent, %s typed by hand is not that person', async (picked, typed) => {
  const onSend = vi.fn();
  render(<Harness onSend={onSend} />);
  await type(picked);
  fireEvent.keyDown(box(), { key: 'Enter' });
  fireEvent.keyDown(box(), { key: 'Enter' });
  expect(onSend).toHaveBeenLastCalledWith(expect.stringContaining('](person:'));
  await type(typed);
  fireEvent.keyDown(box(), { key: 'Enter' });
  expect(onSend).toHaveBeenLastCalledWith(typed);
});

test('beside a picked tag, the same name typed by hand stays words, before it and after it', () => {
  const john = personTag(JOHN.id, JOHN.name);
  const labels = new TagLabels();
  expect(labels.edited(`${john} and `, '@John and @John Smith')).toBe(`${john} and @John Smith`);
  expect(labels.edited(john, '@John @John', '@John '.length)).toBe(`@John ${john}`);
  expect(labels.edited(`a ${john} b`, 'a @John, b', 'a @John,'.length)).toBe(`a ${john}, b`);
  expect(labels.edited(`a ${john} b`, 'a @Jon b', 'a @Jo'.length)).toBe('a @Jon b');
});

test('the key that ends a Hangul syllable does not pick', async () => {
  render(<Harness onSend={vi.fn()} />);
  await type('@김가람');
  fireEvent.keyDown(box(), { key: 'Enter', isComposing: true });
  expect(box().value).toBe('@김가람');
});

test('in a room its people come first and a person outside it is marked', async () => {
  render(<Harness onSend={vi.fn()} whole members={[{ kind: 'person', id: SOL2.id, name: SOL2.name }]} />);
  await type('@이솔');
  const rows = screen.getAllByRole('option').map((o) => o.textContent);
  expect(rows).toHaveLength(2);
  expect(rows[0]).toContain('sol2@acme.example');
  expect(rows[0]).not.toContain("won't be notified");
  expect(rows[1]).toContain("won't be notified");
});

test('an address is not a tag being typed', () => {
  expect(['a@b', 'https://x.example/@b', '@a b'].map(tagQuery)).toEqual([undefined, undefined, undefined]);
  expect(['@', '(@b', 'hi @b', '@b@acme.example'].map(tagQuery)).toEqual(['', 'b', 'b', 'b@acme.example']);
});

test('a tag stands as the name, and as mine to the one it names', () => {
  render(<Viewer.Provider value={KIM.id}><p>{linkify('see [@김가람](person:garam@acme.example "code: garam-dev") https://a.example')}</p></Viewer.Provider>);
  const tag = screen.getByText('@김가람');
  expect(tag.dataset.mine).toBe('true');
  expect(tag.title).toBe(KIM.id);
  expect(screen.getByRole('link').textContent).toBe('https://a.example');
});

test('a tag an agent wrote is drawn the same, and its words are escaped', () => {
  expect(renderMarkdown('ask [@이솔](person:sol@acme.example)')).toContain('<span class="person-tag" title="sol@acme.example" translate="no">@이솔</span>');
  expect(renderMarkdown('[@<img src=x>](person:a%22%3E%3Cb%3E)')).not.toMatch(/<img|<b>/);
  expect(renderMarkdown('`[@이솔](person:sol@acme.example)`')).not.toContain('person-tag');
});

test('what the server gave back is the same message, though it tagged a typed alias', () => {
  const told = '[@김가람](person:garam@acme.example "code: garam-dev") (ok?)';
  expect(sameWords('@garam-dev (ok?)', told)).toBe(true);
  expect(sameWords('[@김가람](person:garam@acme.example) (ok?)', told)).toBe(true);
  expect(sameWords('@garam-dev (no)', told)).toBe(false);
  expect(waitingRow([told], [{ text: '@garam-dev (ok?)' }], 'w1')).toHaveLength(1);
});

test('an account id of any letters survives the tag and the box', () => {
  const id = 'odd (1) "id"한+x';
  const raw = personTag(id, 'A]B');
  expect(splitTags(raw)).toEqual([expect.objectContaining({ id, name: 'A B' })]);
  const labels = new TagLabels();
  expect(labels.edited(`x ${raw}!`, `${labels.shown(`x ${raw}!`)}?`)).toBe(`x ${raw}!?`);
  expect(plainTags(raw)).toBe('@A B');
});

test('editing a message keeps whom it tagged', () => {
  const onSend = vi.fn();
  render(<QuestionEditor original="[@이솔](person:sol@acme.example) hi" onCancel={vi.fn()} onSend={onSend} label="고치기" />);
  const area = screen.getByLabelText('고치기') as HTMLTextAreaElement;
  expect(area.value).toBe('@이솔 hi');
  fireEvent.change(area, { target: { value: '@이솔 hello' } });
  fireEvent.keyDown(area, { key: 'Enter' });
  expect(onSend).toHaveBeenCalledWith('[@이솔](person:sol@acme.example) hello');
});
