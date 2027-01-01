// Purpose: invariant — what the person says is written whole into a field that takes it, never into one for a secret, never over what they
// typed, and nothing is sent. Rule: QAP-C28
import { cleanup, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { AskQuestion } from '../components/AskQuestion';
import { fieldsTold } from './fields';
import { Addresses } from './addresses';
import { Writing } from './writing';

const onSend = vi.fn();
function Box({ start = '' }: { start?: string }) {
  const [text, setText] = useState(start);
  return <form onSubmit={onSend}><textarea aria-label="Message" data-voice-writes="message" value={text} onChange={(e) => setText(e.target.value)} /></form>;
}
const box = () => screen.getByLabelText('Message') as HTMLTextAreaElement;
const said = (...texts: string[]) => texts.map((text) => ({ text }));

let writing: Writing;
let addresses: Addresses;
beforeEach(() => {
  vi.useFakeTimers();
  vi.spyOn(document, 'hasFocus').mockReturnValue(true);
  onSend.mockClear();
  addresses = new Addresses();
  writing = new Writing(addresses);
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.restoreAllMocks();
});
async function write(args: Record<string, unknown>, heard: { text: string; written?: boolean }[] = [], takenBack?: () => boolean) {
  const done = writing.run({ asking: '', ...args }, heard, takenBack);
  await vi.advanceTimersByTimeAsync(3_000);
  return done;
}

const LONG = '이번 분기에는 거래처 세 곳의 정산이 늦어졌습니다. 다음 달 첫 주에 담당자끼리 만나서 순서를 다시 정하기로 했습니다.';

it('writes the words, silently and without sending them', async () => {
  render(<Box />);
  const done = await write({ text: LONG, asking: '이렇게 적어 줘' }, said(`이렇게 적어 줘 ${LONG}`));
  expect(box().value).toBe(LONG);
  expect(done).toMatchObject({ result: { ok: true, field: 'Message' }, when: 'silent' });
  expect(onSend).not.toHaveBeenCalled();
});

// incident - asked to answer a question card in the person's words, the field got the request itself in front of the answer.
it('writes an answer into a card without the words that only pointed at the card, and drops none of a dictation', async () => {
  render(<><AskQuestion questions={[{ header: 'Where', question: 'Where does it go?', options: [{ label: 'An issue' }] }]} onAnswer={vi.fn()} /><Box /></>);
  const words = '저기 휴먼인더루프 뜬 거에 답 좀 해 줘. 공지 메시지 방에 올리되 제목에 점심이라고 꼭 넣어 달라고 적어 줘.';
  const text = '공지 메시지 방에 올리되 제목에 점심이라고 꼭 넣어 줘.';
  // The name as a model gives it back.
  await write({ text, source: 'said', field: 'Where: Where does it go?' }, said(words));
  expect(document.querySelector<HTMLInputElement>('.ask-question__other')!.value).toBe(text);
  await write({ text, source: 'said', field: 'Message' }, said(words));
  expect(box().value).toBe(words);
});

it('has the voice say where it stands to a person who is in another window', async () => {
  vi.mocked(document.hasFocus).mockReturnValue(false);
  render(<Box />);
  const done = await write({ text: '내일 세 시' });
  expect(box().value).toBe('내일 세 시');
  expect(done).toMatchObject({ result: { ok: true, next: expect.any(String) }, mustSpeak: true });
  expect(done.when).toBeUndefined();
});

it('writes what was heard when the model leaves words out, also when their writing comes late', async () => {
  render(<Box />);
  const heard = said('이렇게 적어 줘 이번 분기에는 거래처');
  const done = writing.run({ text: '정산이 늦어져서 다음 달에 만납니다.', asking: '이렇게 적어 줘' }, heard);
  await vi.advanceTimersByTimeAsync(300);
  heard[0].text += LONG.slice('이번 분기에는 거래처'.length);
  await vi.advanceTimersByTimeAsync(1_000);
  expect((await done).result).toMatchObject({ ok: true, note: expect.any(String) });
  expect(box().value).toBe(LONG);
});

it('adds each further piece where the caret is, after what the person typed', async () => {
  render(<Box start="먼저 쓴 글" />);
  const heard: { text: string; written?: boolean }[] = said('첫 번째 문장입니다');
  await write({ text: '첫 번째 문장입니다.' }, heard);
  heard.push({ text: '두 번째 문장입니다' });
  await write({ text: '두 번째 문장입니다.' }, heard);
  expect(box().value).toBe('먼저 쓴 글 첫 번째 문장입니다. 두 번째 문장입니다.');
  box().focus();
  box().setSelectionRange(0, 0);
  await write({ text: '맨 앞.' });
  expect(box().value.startsWith('맨 앞. 먼저')).toBe(true);
});

it('checks words said in several breaths against all of them', async () => {
  render(<Box />);
  await write({ text: '두 번째 문장이 더 길게 이어집니다.' }, said('첫 번째 문장은 이렇게 시작합니다', '두 번째 문장이 더 길게 이어집니다'));
  expect(box().value).toBe('두 번째 문장이 더 길게 이어집니다.');
  await write({ text: '세 번째 문장도 있습니다. 네 번째 문장이 끝입니다.' }, said('세 번째 문장도 있습니다', '네 번째 문장이 끝입니다'));
  expect(box().value).toBe('두 번째 문장이 더 길게 이어집니다. 세 번째 문장도 있습니다. 네 번째 문장이 끝입니다.');
});

it('writes a piece once, though the model did not learn that it was written and gives it again', async () => {
  render(<Box />);
  await write({ text: '첫 번째 문장입니다.' }, said('첫 번째 문장입니다'), () => true);
  await write({ text: '첫 번째 문장입니다. 두 번째 문장입니다.' }, said('첫 번째 문장입니다', '두 번째 문장입니다'));
  expect(box().value).toBe('첫 번째 문장입니다. 두 번째 문장입니다.');
});

it('puts a correction in the place of what it wrote, and never in that of what the person typed', async () => {
  render(<Box start="사람이 쓴 글" />);
  await write({ text: '세 시에 만나요.' });
  await write({ text: '네 시에 만나요.', instead: true }, said('세 시 말고 네 시로 고쳐 줘'));
  expect(box().value).toBe('사람이 쓴 글 네 시에 만나요.');
  cleanup();
  render(<Box start="사람이 쓴 글" />);
  expect((await write({ text: '다른 글', instead: true })).result).toMatchObject({ error: expect.any(String) });
  expect(box().value).toBe('사람이 쓴 글');
});

it('writes into the field of a card before the message box, or into the one that was named, and answers nothing', async () => {
  const onAnswer = vi.fn();
  render(<>
    <AskQuestion questions={[{ header: '', question: 'Which branch?' }, { header: '', question: 'Which month?' }]} onAnswer={onAnswer} />
    <Box />
  </>);
  await write({ text: '강남' });
  await write({ text: '오월', field: 'month' });
  await write({ text: '안녕하세요', field: 'Message' });
  const values = screen.getAllByRole('textbox').map((el) => (el as HTMLInputElement).value);
  expect(values).toEqual(['강남', '오월', '안녕하세요']);
  expect(onAnswer).not.toHaveBeenCalled();
});

it('neither writes into nor tells of a field for a secret, a hidden card, or what stands behind a dialog', async () => {
  render(<>
    <input type="password" aria-label="Secret" />
    <input type="password" aria-label="Marked by mistake" data-voice-writes="card" />
    <input type="text" aria-label="Shown key" />
    <div hidden><input aria-label="Folded card" data-voice-writes="card" /></div>
  </>);
  expect(fieldsTold()).toEqual([]);
  const done = await write({ text: '비밀' });
  expect(done).toMatchObject({ result: { error: expect.any(String), fields: [] }, mustSpeak: true });
  expect(screen.getAllByLabelText(/./).map((el) => (el as HTMLInputElement).value)).toEqual(['', '', '', '']);

  render(<><Box /><div role="dialog" aria-modal="true" /></>);
  expect(fieldsTold()).toEqual([]);
});

it('tells of a field by its name and length, not by what stands in it', () => {
  render(<Box start="적힌 글" />);
  box().focus();
  expect(fieldsTold()).toEqual([{ name: 'Message', kind: 'message', characters: 4, caret: true }]);
});

it('writes nothing where the field is too short for it, and says so', async () => {
  render(<input aria-label="Title" data-voice-writes="card" maxLength={5} defaultValue="" />);
  expect((await write({ text: '여섯 글자 넘음' })).result).toMatchObject({ error: expect.stringContaining('5') });
  expect((screen.getByLabelText('Title') as HTMLInputElement).value).toBe('');
});

// incident - asked to put the address on the screen into the message box, the voice said that it had. What was heard had been written in
// place of the address, or nothing at all, and the answer it was given said only that it went well.
const ADDRESS = 'https://docs.example.com/guide?id=7';
const ASKED = '아까 화면에 있던 그 주소를 채팅창에 넣어 줘';

it('puts a thing from the screen into the field, not the words that asked for it', async () => {
  render(<Box />);
  addresses.see({ links: [{ name: 'Guide', address: ADDRESS }] });
  const done = await write({ text: ADDRESS, asking: '채팅창에 넣어 줘', source: 'elsewhere' }, said(ASKED));
  expect(box().value).toBe(ADDRESS);
  expect(done).toMatchObject({ result: { ok: true, wrote: ADDRESS, next: expect.any(String) }, mustSpeak: true });
  cleanup();
  render(<Box />);
  // The model takes it for dictation.
  await write({ text: ADDRESS, asking: '', source: 'said' }, said(ASKED));
  expect(box().value).toBe(ADDRESS);
  cleanup();
  render(<Box />);
  await write({ text: '3분기 매출 보고서', asking: '넣어 줘', source: 'elsewhere' }, said('그 제목을 채팅창에 넣어 줘'));
  expect(box().value).toBe('3분기 매출 보고서');
});

it('writes no address that nothing gave', async () => {
  render(<Box />);
  addresses.see(`[Guide](${ADDRESS}).`);
  const done = await write({ text: 'https://docs.example.com/made-up', source: 'elsewhere' }, said(ASKED));
  expect(box().value).toBe('');
  expect(done).toMatchObject({ result: { error: expect.stringContaining('made-up') }, mustSpeak: true });
  expect((await write({ text: 'https://said.example.com/a', source: 'said' }, said('https://said.example.com/a'))).result).toMatchObject({ ok: true });
});

it('tells what stands in the field, and that nothing does when the screen threw it out', async () => {
  render(<Box />);
  const heard = said(`이렇게 적어 줘 ${LONG}`);
  expect((await write({ text: '정산이 늦어졌습니다.', asking: '이렇게 적어 줘', source: 'said' }, heard)).result).toMatchObject({ ok: true, wrote: LONG, note: expect.stringContaining('not your text') });
  cleanup();
  const Refuses = () => <textarea aria-label="Refuses" data-voice-writes="message" value="" onChange={() => undefined} />;
  render(<Refuses />);
  const done = await write({ text: '내일 세 시', source: 'said' }, said('내일 세 시'));
  expect(done).toMatchObject({ result: { error: expect.any(String) }, mustSpeak: true });
  expect(done.result).not.toHaveProperty('ok');
});
