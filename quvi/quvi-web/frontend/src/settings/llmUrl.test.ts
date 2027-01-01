// Purpose: invariant — 공급자를 바꿔도 Endpoint URL 칸에 앞 공급자의 주소가 그대로 남아 404 로 드러나던 것을, 칸 바로 아래에서 고른 공급자의 꼴과
// [그 꼴로 바꾸기] 로 알린다. 확실히 다른 계열의 주소일 때만 말한다. web_quvi settings-llm-url-form-hint.test.mjs 를 옮겼다.
import { describe, expect, it } from 'vitest';
import { hostOf, modelNameMismatch, urlMismatch } from './llmUrl';

describe('urlMismatch', () => {
  it('Chat Completions 계열에 gemini 꼴 주소가 있으면 호스트에서 세운 주소를 준다', () => {
    expect(urlMismatch('vllm', 'https://llm.example.com/v1beta/models/model-a:generateContent'))
      .toEqual({ family: 'gemini', suffix: '/v1', fixed: 'https://llm.example.com/v1' });
  });

  it('스킴이 없는 주소도 호스트까지 읽고, openrouter 는 /api/v1 이다', () => {
    expect(urlMismatch('openrouter', 'llm.example.com/v1beta/models/m:streamGenerateContent')?.fixed).toBe('llm.example.com/api/v1');
  });

  it('claude 꼴 주소도 잡는다', () => {
    expect(urlMismatch('gpt', 'https://h.example/v1/messages')?.family).toBe('claude');
  });

  it('맞는 꼴·모르는 꼴·호스트로 못 세우는 공급자·빈 칸에는 아무 말도 하지 않는다', () => {
    expect(urlMismatch('vllm', 'https://h.example/v1')).toBeNull();
    expect(urlMismatch('vllm', 'https://h.example/v1/chat/completions')).toBeNull();
    expect(urlMismatch('vllm', 'https://h.example/custom')).toBeNull();
    expect(urlMismatch('gemini', 'https://h.example/v1/messages')).toBeNull();
    expect(urlMismatch('vertex-endpoint', 'https://h.example/v1/messages')).toBeNull();
    expect(urlMismatch('vllm', '')).toBeNull();
  });
});

describe('modelNameMismatch', () => {
  it('이름이 다른 공급자의 꼴일 때만 그 공급자를 말한다', () => {
    expect(modelNameMismatch('gpt', 'claude-sonnet')).toBe('claude');
    expect(modelNameMismatch('claude', 'gpt-5')).toBe('gpt');
    expect(modelNameMismatch('claude', 'claude-sonnet')).toBeNull();
    expect(modelNameMismatch('vllm', 'gpt-5')).toBeNull();
  });
});

describe('hostOf', () => {
  it.each([
    ['https://llm.example.com/v1', 'llm.example.com'],
    ['http://10.0.0.5:8000/v1', '10.0.0.5:8000'],
    ['https://user:secret@llm.example.com/v1', 'llm.example.com'],
    ['llm.example.com/v1', 'llm.example.com/v1'],
    ['localhost:8000/v1', 'localhost:8000/v1'],
  ])('%s 는 %s 로 보인다', (url, host) => {
    expect(hostOf(url)).toBe(host);
  });
});
