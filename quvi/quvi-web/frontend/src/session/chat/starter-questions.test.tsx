// Purpose: invariant — the empty conversation's Starter Questions turn inside the composer, every one received, one every
// 3.5 s and back to the first after the last. Tab with nothing written fills the input with the one showing and does not
// send it; any other Tab keeps moving focus. A filled question is sent like a typed one, as the conversation's first
// message. What cannot be read leaves the product hint and no question.
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { act, cleanup, fireEvent, render } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { NewConversation } from '../NewConversation';
import { keepDraft, NEW_CONVERSATION, takeHandoff } from './drafts';
import { questionsOf, ROTATE_MS } from './starter-questions';

const FIXTURES = resolve(process.cwd(), '../../contracts/fixtures/valid');
const read = (file: string) => JSON.parse(readFileSync(resolve(FIXTURES, file), 'utf8'));

const FIVE = ['첫째 질문', '둘째 질문', '셋째 질문', '넷째 질문', '다섯째 질문'];
let questions: string[] | 'down';
let calls: { url: string; init?: RequestInit }[];

const json = (body: unknown) => new Response(JSON.stringify(body), { status: 200 });

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval', 'setTimeout', 'clearTimeout'] });
  questions = FIVE;
  calls = [];
  // 빈 대화의 초안은 남는다 — 앞 시험이 채운 글이 다음 시험의 입력칸에 서지 않게.
  keepDraft(NEW_CONVERSATION, '');
  window.history.replaceState(null, '', '/');
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url === '/api/auth/token') return json({ accessToken: 'token', expiresIn: 3600 });
    if (url.startsWith('/api/starter-questions')) {
      if (questions === 'down') return new Response('{}', { status: 500 });
      return json({ questions: questions.map((question) => ({ question })), redrawable: false });
    }
    if (url === '/api/sessions' && init?.method === 'POST') return json({ id: 's1' });
    return json({});
  }));
  vi.spyOn(console, 'warn').mockImplementation(() => undefined);
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  window.history.replaceState(null, '', '/');
});

async function settle() {
  await act(async () => {
    for (let i = 0; i < 20; i++) await Promise.resolve();
  });
}

async function open() {
  render(<NewConversation />);
  await settle();
  await settle();
}

const input = () => document.getElementById('questionInput') as HTMLTextAreaElement;
const guideLines = () => [...document.querySelectorAll('#starterQuestionGuide .question-guide__line')];
const showing = () => guideLines().filter((l) => l.classList.contains('is-current')).map((l) => l.textContent);
const tick = (ms: number) => act(() => { vi.advanceTimersByTime(ms); });

// 브라우저의 기본 동작(포커스 이동)을 막았는지 돌려준다.
function pressTab(extra: Partial<KeyboardEventInit> = {}): boolean {
  return !fireEvent.keyDown(input(), { key: 'Tab', ...extra });
}

const sent = () => calls.filter((c) => c.url === '/api/sessions' && c.init?.method === 'POST');

describe('Starter Questions in the empty composer', () => {
  test('are read once, with nothing to name', async () => {
    await open();

    expect(calls.filter((c) => c.url.startsWith('/api/starter-questions')).map((c) => c.url))
      .toEqual(['/api/starter-questions']);
  });

  test('every question received turns, one every 3.5 s, and the first comes after the last', async () => {
    await open();

    expect(guideLines()).toHaveLength(5);
    expect(showing()).toEqual(['첫째 질문']);
    for (const question of FIVE.slice(1)) {
      await tick(ROTATE_MS);
      expect(showing()).toEqual([question]);
    }
    await tick(ROTATE_MS);
    expect(showing()).toEqual(['첫째 질문']);
  });

  test('one question does not turn', async () => {
    questions = ['하나뿐'];
    await open();

    await tick(10_000);
    expect(showing()).toEqual(['하나뿐']);
    expect(document.querySelector('#starterQuestionGuide .is-leaving')).toBeNull();
  });

  test('with questions the placeholder is one space and the input keeps its name; without, the hint', async () => {
    await open();
    expect(input().placeholder).toBe(' ');
    expect(input().getAttribute('aria-label')).toBe('Message');

    cleanup();
    questions = [];
    await open();
    expect(input().placeholder).toBe('What would you like to find out?');
    expect(document.getElementById('starterQuestionGuide')).toBeNull();
  });

  test('Tab fills the input with the question showing at that moment and does not send it', async () => {
    await open();
    await tick(ROTATE_MS);

    expect(pressTab()).toBe(true);

    expect(input().value).toBe('둘째 질문');
    expect(sent()).toHaveLength(0);
  });

  test('a filled question is sent like a typed one — the first message of the conversation it opens', async () => {
    await open();
    pressTab();
    fireEvent.keyDown(input(), { key: 'Enter' });
    await settle();

    expect(sent()).toHaveLength(1);
    // The conversation opens empty and the question goes to it as its first message (posted there after the purpose gate).
    expect(JSON.parse(String(sent()[0].init?.body))).not.toHaveProperty('firstMessage');
    expect(takeHandoff('s1')?.firstMessage).toBe('첫째 질문');
    expect(window.location.pathname).toBe('/session/s1');
  });

  test('Tab stays a focus move: with something written, with Shift, while composing', async () => {
    await open();

    fireEvent.change(input(), { target: { value: '쓰던 글' } });
    expect(pressTab()).toBe(false);
    expect(input().value).toBe('쓰던 글');

    fireEvent.change(input(), { target: { value: '' } });
    expect(pressTab({ shiftKey: true })).toBe(false);
    expect(pressTab({ isComposing: true } as KeyboardEventInit)).toBe(false);
    expect(pressTab({ keyCode: 229 })).toBe(false);
    expect(input().value).toBe('');
  });

  test('questions that cannot be read leave no guide, nothing to fill, and Tab a focus move', async () => {
    questions = 'down';
    await open();

    expect(document.getElementById('starterQuestionGuide')).toBeNull();
    expect(pressTab()).toBe(false);
    expect(input().value).toBe('');
    expect(input().placeholder).toBe('What would you like to find out?');
  });
});

test('the list reads the example the agent writes', () => {
  expect(questionsOf(read('web-agent.starter-question-list.basic.json'))).toEqual(['지난달 매출은?',
    'Which regions grew fastest this quarter?']);
  expect(questionsOf(read('web-agent.starter-question-list.empty.json'))).toEqual([]);
});
