import { afterEach, describe, expect, it } from 'vitest';
import { noticeText } from './format';
import type { NoticeEntry } from './types';

const notice = (over: Partial<NoticeEntry>): NoticeEntry => ({ type: 'notice', id: 'n1', level: 'error', text: 'raw line', ...over });

describe('noticeText', () => {
  afterEach(() => {
    document.documentElement.lang = '';
  });

  it('says which side failed and why, in the page language', () => {
    document.documentElement.lang = 'ko';
    expect(noticeText(notice({ code: 'failure.llm.auth', source: 'vllm' }))).toBe('LLM 인증 실패 (vllm)');
    expect(noticeText(notice({ level: 'warn', code: 'failure.mcp.auth', source: 'quvi.example' })))
      .toBe('MCP Server quvi.example: 인증 실패');
    document.documentElement.lang = 'en';
    expect(noticeText(notice({ code: 'failure.llm.context_overflow', source: 'gpt' }))).toBe('LLM context too long (gpt)');
  });

  it('adds the one line a provider gave when it refused a call, and only when there is one', () => {
    document.documentElement.lang = 'en';
    expect(noticeText(notice({ code: 'failure.llm.provider', source: 'gemini', detail: 'maxOutputTokens must be at most 1048576' })))
      .toBe('LLM server error (gemini) — maxOutputTokens must be at most 1048576');
    expect(noticeText(notice({ code: 'failure.llm.provider', source: 'gemini' }))).toBe('LLM server error (gemini)');
  });

  it('says a turn that died unexpectedly with its error id, in the page language', () => {
    document.documentElement.lang = 'en';
    expect(noticeText(notice({ code: 'failure.turn.other', source: 'wf-1' })))
      .toBe('Something went wrong while processing. If it keeps happening, contact your administrator. (Error ID: wf-1)');
  });

  it('says why Claude Code or Codex stopped in the middle of a turn', () => {
    document.documentElement.lang = 'ko';
    expect(noticeText(notice({ code: 'failure.orchestrator.out_of_memory', source: 'claude', detail: 'killed' })))
      .toBe('이 대화의 샌드박스 메모리가 모자라 Claude Code 이(가) 멈췄습니다. 무거운 명령은 나누어 돌려 주세요. — killed');
    expect(noticeText(notice({ code: 'failure.orchestrator.silence', source: 'claude', detail: 'no event for 15 minutes' })))
      .toBe('Claude Code 이(가) 오랫동안 아무 응답이 없어 멈췄습니다.');
    document.documentElement.lang = 'en';
    expect(noticeText(notice({ code: 'failure.orchestrator.other', source: 'codex' }))).toBe('Codex stopped before it finished answering.');
  });

  it('says which scheduled work failed or was turned off, and why', () => {
    document.documentElement.lang = 'ko';
    expect(noticeText(notice({ code: 'trigger.failed', source: '아침 요약', detail: '모델이 없습니다' })))
      .toBe("시켜 둔 일 '아침 요약'이(가) 실패했습니다 — 모델이 없습니다");
    document.documentElement.lang = 'en';
    expect(noticeText(notice({ code: 'trigger.off', source: 'Morning summary', detail: '5 failures in a row' })))
      .toBe('Your scheduled work "Morning summary" was turned off — 5 failures in a row');
  });

  it('falls back to the line the server wrote for a reason or notice it does not know', () => {
    document.documentElement.lang = 'en';
    expect(noticeText(notice({ code: 'failure.llm.brand_new', source: 'vllm' }))).toBe('LLM failed (vllm)');
    expect(noticeText(notice({ code: 'agent.notice' }))).toBe('raw line');
    expect(noticeText(notice({ code: 'failure.llm.auth' }))).toBe('raw line');
  });
});
