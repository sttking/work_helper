// Purpose: invariant — asked in words, only a message whose own menu offers it is picked to be answered, the draft stays, and nothing is told as picked when none was.
// Rule: QAP-C43
import { useState } from 'react';
import { act as acting, cleanup, render } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { useBubbleMenu } from '../session/chat/bubbleMenu';
import { Quoting, useQuoting, withQuote } from '../session/chat/quote';
import { act } from './hands';

afterEach(cleanup);

function Said({ text, mine, live }: { text: string; mine?: boolean; live?: boolean }) {
  const { bubble } = useBubbleMenu(text, useQuoting(live ? '' : text));
  return <div data-row={text}><div className={mine ? 'message-user' : 'message-agent'}><div className="bubble-touch" {...bubble}>{text}</div></div></div>;
}
let draft: string;
function Talk({ live }: { live: boolean }) {
  const [written, write] = useState('It is late');
  draft = written;
  return (
    <Quoting.Provider value={(words) => write((was) => withQuote(was, words))}>
      <div className="chat-message-area">
        <Said mine text="How were sales?" /><Said text="31 in the East" />
        <Said mine text="And the budget?" /><Said text="It is spent" live={live} />
      </div>
    </Quoting.Provider>
  );
}
const reply = async (ref: string, value = '', asked = false) => {
  let did: Awaited<ReturnType<typeof act>>;
  await acting(async () => { did = await act({ action: 'reply', ref, value }, asked); });
  return did!;
};

it('quotes the one that was meant before what stands in the box', async () => {
  render(<Talk live={false} />);
  expect(await reply('')).toEqual({ ok: true, replying: { what: 'answer', line: 'It is spent' } });
  expect(draft).toBe('> It is spent\n\nIt is late');
  await reply('answer', 'the east');
  expect(draft).toBe('> 31 in the East\n\nIt is late');
  expect(await reply('And the budget?')).toMatchObject({ replying: { line: 'And the budget?' } });
  await reply('question', '', true);
  expect(draft).toBe('> How were sales?\n\nIt is late');
});

it('passes over an answer that is still written, and takes it once it is whole', async () => {
  const { rerender } = render(<Talk live />);
  expect(await reply('')).toMatchObject({ replying: { line: '31 in the East' } });
  expect(await reply('', 'spent')).toMatchObject({ ok: false, reason: 'not-here' });
  expect(draft).toBe('> 31 in the East\n\nIt is late');
  rerender(<Talk live={false} />);
  expect(await reply('', 'spent')).toMatchObject({ replying: { line: 'It is spent' } });
});

it('of an answer in several bubbles, quotes and tells the bubble that was meant, not the last one', async () => {
  const parts = ['The budget is 31', 'The grounds are these', 'Shall I go on?'];
  // As SessionScreen draws it: each bubble copies the whole answer and quotes its own words.
  function Part({ text }: { text: string }) {
    const { bubble } = useBubbleMenu(parts.join('\n\n'), useQuoting(text));
    return <div className="message-agent"><div className="bubble-touch" {...bubble}>{text}</div></div>;
  }
  function Split() {
    const [written, write] = useState('It is late');
    draft = written;
    return <Quoting.Provider value={(words) => write((was) => withQuote(was, words))}>{parts.map((text) => <Part key={text} text={text} />)}</Quoting.Provider>;
  }
  render(<Split />);
  expect(await reply('answer', 'budget')).toEqual({ ok: true, replying: { what: 'answer', line: 'The budget is 31' } });
  expect(draft).toBe('> The budget is 31\n\nIt is late');
  expect(await reply('')).toEqual({ ok: true, replying: { what: 'answer', line: 'Shall I go on?' } });
  expect(draft).toBe('> Shall I go on?\n\nIt is late');
});
