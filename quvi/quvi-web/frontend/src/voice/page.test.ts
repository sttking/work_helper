// Purpose: contract — the voice model gets the app's own tools under names it takes, and always an answer to a call.
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { expect, it, vi } from 'vitest';
import type { AppTools } from '../host/appTools';
import en from '../i18n/en.json';
import ko from '../i18n/ko.json';
import { t } from '../i18n';
import { answerApp, briefFor, instructionsFor, runTool, toolsOf } from './page';

const tool = (name: string) => ({ name, description: name, inputSchema: { type: 'object' } });
const page = (tools: unknown) => ({ id: 'sales', name: 'Sales', state: () => ({ month: 3 }), tools: () => tools as Pick<AppTools, 'list' | 'call'> | null });

it('offers the tools of the app, without a name the model does not take or our own', async () => {
  const list = vi.fn(async () => ['show_month', 'a.b', 'carry_on', 'turn_off', 'update_app', 'ask_agent', 'stop_agent'].map(tool));
  expect(await toolsOf(page({ list }))).toEqual([{ name: 'show_month', description: 'show_month', parameters: { type: 'object' } }]);
  expect(await toolsOf(page(null))).toEqual([]);
});

it('tells the model the language of the screen, and lets the person speak another', () => {
  const { documentElement } = document;
  const before = documentElement.lang;
  for (const [lang, name] of [['ko', 'Korean'], ['en', 'English']]) {
    documentElement.lang = lang;
    expect(instructionsFor(null)).toContain(`speak in ${name}, or in the language the person speaks to you`);
  }
  documentElement.lang = before;
});

it('gives back what the app answered, its data and its refusal', async () => {
  const call = vi.fn().mockResolvedValueOnce({ content: [{ type: 'text', text: 'done' }], structuredContent: { total: 3 } })
    .mockResolvedValueOnce({ content: [{ type: 'text', text: 'no such month' }], isError: true });
  expect(await runTool(page({ call }), 'show_month', { month: 3 })).toEqual({ result: { text: 'done', data: { total: 3 } } });
  expect(call).toHaveBeenCalledWith('show_month', { month: 3 }, expect.any(Number));
  expect(await runTool(page({ call }), 'show_month', { month: 13 })).toEqual({ result: { error: 'no such month' } });
});

it('answers a call that failed or found no app', async () => {
  const call = vi.fn().mockRejectedValue(new Error('x'));
  expect(await runTool(page({ call }), 'show_month', {})).toEqual({ result: { error: 'failed' } });
  expect(await runTool(page(null), 'show_month', {})).toEqual({ result: { error: 'the app is no longer open' } });
});

it('gives the agent the request, and apart from it the mark, what was said, the app, its state and what it offers', async () => {
  const { text, spoken: brief } = await briefFor(page({ list: async () => [tool('show_month')] }), 'Why did March fall?', []);
  expect(text).toBe('Why did March fall?');
  const { text: same, spoken: said } = await briefFor(null, 'Why did March fall?', [{ text: 'Why is mine so low?' }, { text: 'In March' }]);
  expect(same).toBe('Why did March fall?');
  expect(said).toContain('- Why is mine so low?\n- In March');
  for (const one of [brief, said]) expect(one.split('\n')[0]).toBe(t('voice.brief'));
  for (const part of ['"appId":"sales"', '{"month":3}', '"name":"show_month"']) expect(brief).toContain(part);
});

it('marks a request as the instructions of the agent know it, in every language', () => {
  const told = readFileSync(resolve(process.cwd(), '../../quvi-agent/src/main/resources/prompts/voice.prompt'), 'utf8');
  for (const words of [ko, en]) expect(told).toContain(`\`${words['voice.brief']}\``);
});

it('heads what was said as the server knows it, in every language, and keeps a reply on one line', async () => {
  for (const [language, words] of Object.entries({ ko, en })) {
    const server = JSON.parse(readFileSync(resolve(process.cwd(), `../../quvi-agent/src/main/resources/words/${language}.json`), 'utf8'));
    expect(server['sub.voice.said']).toBe(words['voice.brief.said']);
    expect(server['sub.meeting.said']).toBe(words['voice.meeting.hand.said']);
    expect(`${server['sub.voice.did']}{tools}`).toBe(words['voice.brief.did']);
    expect(`${server['sub.voice.reply']}{words}`).toBe(words['voice.brief.reply']);
  }
  const { spoken } = await briefFor(null, 'Go on', [{ text: 'Go on', reply: 'Two:\n- one\n\n- two' }]);
  expect(spoken).toContain(`- Go on (${t('voice.brief.reply', { words: 'Two: - one - two' })})`);
});

it('calls the app for the agent in order, stops at the first that fails, and tells what the app offers and its state', async () => {
  const call = vi.fn().mockResolvedValueOnce({ content: [{ type: 'text', text: 'ok' }] }).mockResolvedValueOnce({ content: [{ type: 'text', text: 'no' }], isError: true });
  const steps = ['a', 'b', 'c'].map((name) => ({ action: 'call', tool: name, args: { month: 3 } }));
  const look = { type: 'canvasLook' as const, id: 'k', mode: 'app' as const, actions: steps, state: 'open' as const };
  expect(await answerApp(page({ call, list: async () => [tool('a')] }), look, () => false)).toEqual({ ok: true, shape: {
    actions: [{ action: 'call', tool: 'a', ok: true, result: 'ok' }, { action: 'call', tool: 'b', ok: false, reason: 'tool-failed', result: 'no' },
      { action: 'call', tool: 'c', ok: false, reason: 'not-done' }], tools: [tool('a')], context: '' } });
  expect(call).toHaveBeenCalledTimes(2);
  expect(await answerApp(page(null), look, () => false)).toEqual({ ok: false, reason: 'app-closed' });
});

it('begins no further call for the agent once the work is dropped', async () => {
  let stopped = false;
  const call = vi.fn(async () => { stopped = true; return { content: [{ type: 'text', text: 'ok' }] }; });
  const steps = ['a', 'b', 'c'].map((name) => ({ action: 'call', tool: name, args: {} }));
  const look = { type: 'canvasLook' as const, id: 'k', mode: 'app' as const, actions: steps, state: 'open' as const };
  expect(await answerApp(page({ call, list: async () => [] }), look, () => stopped)).toMatchObject({ shape: {
    actions: [{ tool: 'a', ok: true }, { tool: 'b', reason: 'not-done' }, { tool: 'c', reason: 'not-done' }] } });
  expect(call).toHaveBeenCalledTimes(1);
});

// incident - work was handed to the agent with "that address", and no address.
it('gives the agent the addresses of the talk when the request names none', async () => {
  const address = 'https://docs.example.com/guide';
  expect((await briefFor(null, 'Read that address', [], [address])).spoken).toContain(`${t('voice.brief.addresses')}:\n- ${address}`);
  expect((await briefFor(null, 'Read https://a.example.com', [], [address])).spoken).not.toContain(address);
  expect((await briefFor(null, 'Hello', [], [])).spoken).not.toContain(t('voice.brief.addresses'));
});

it('tells the agent what the voice made of the words itself, and what follows by itself', async () => {
  const { spoken } = await briefFor(null, 'Why is the map slow?', [{ text: 'Open the sales', did: ['open_screen'], reply: 'There it is.' }, { text: 'Why is it slow?' }], [], { cut: true, next: ['Find the holidays'] });
  expect(spoken).toContain(`${t('voice.brief.said')}:\n- ${t('voice.brief.cut')}\n- Open the sales (${t('voice.brief.did', { tools: 'open_screen' })}; ${t('voice.brief.reply', { words: 'There it is.' })})\n- Why is it slow?`);
  expect(spoken).toContain(`${t('voice.brief.next')}:\n- Find the holidays`);
});
