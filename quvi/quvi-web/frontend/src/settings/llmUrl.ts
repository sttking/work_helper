// web_quvi static/js/operations/settings-llm-url.js — Endpoint URL 이 고른 공급자의 꼴인지, 모델 이름이 그 공급자의 꼴인지 가른다.
//
// 공급자를 바꿔도 URL 칸은 앞 공급자의 주소 그대로 남는다 — Chat Completions 계열은 호스트·`…/v1`·전체 경로를 다 받아 주지만(LLM-C1)
// 다른 계열의 전체 경로는 받지 못해 404 로 드러난다. 확실히 다른 계열인 꼴만 잡고, 모르는 꼴은 아무 말도 하지 않는다 — 맞는 주소를
// 틀렸다고 하는 쪽이 더 나쁘다.

/** URL 이 끝나는 꼴로 가르는 공급자 계열. 위에서부터 처음 맞는 것. */
const SHAPES = [
  { family: 'gemini', test: /:(?:stream)?generateContent(?:[?#].*)?$/i },
  { family: 'claude', test: /\/v1\/messages\/?(?:[?#].*)?$/i },
];

/** 주소를 호스트에서 다시 세울 수 있는 공급자와 그 꼴. 나머지 공급자의 주소 꼴은 호스트에서 만들 수 없다. */
const FORMS: Record<string, string> = {
  vllm: '/v1',
  gpt: '/v1',
  openrouter: '/api/v1',
};

const HOST = /^((?:[a-z][a-z0-9+.-]*:\/\/)?[^/?#\s]+)/i;

/** 공급자와 다른 계열의 주소일 때만 — `suffix` 는 그 공급자가 호스트 뒤에 쓰는 꼴, `fixed` 는 지금 호스트에서 그 꼴로 세운 주소. */
export function urlMismatch(modelType: string, url: string): { family: string; suffix: string; fixed: string } | null {
  const suffix = FORMS[String(modelType || '').toLowerCase()];
  const text = String(url || '').trim();
  if (suffix === undefined || !text) return null;
  const shape = SHAPES.find((s) => s.test.test(text));
  const host = HOST.exec(text);
  if (!shape || !host) return null;
  return { family: shape.family, suffix, fixed: host[1] + suffix };
}

/** 주소에서 서버만 — 읽지 못하는 주소는 적힌 그대로. */
export function hostOf(url: string): string {
  const text = url.trim();
  try {
    return new URL(text).host || text;
  } catch {
    return text;
  }
}

/** 모델 이름이 그 이름의 공급자에서만 쓰는 꼴이다. 위에서부터 처음 맞는 것. */
const NAME_FAMILIES = [
  { family: 'claude', test: /^claude/i },
  { family: 'gemini', test: /^gemini/i },
  { family: 'gpt', test: /^(?:gpt-|chatgpt|o\d)/i },
];

/** 이름이 어느 계열의 것인지 확실한 공급자만 — vllm·openrouter·vertex 는 어느 계열의 모델이든 싣는다. */
const NAME_OWNERS = new Set(['claude', 'gemini', 'gpt']);

/** 공급자와 다른 계열의 이름일 때만 그 계열. */
export function modelNameMismatch(modelType: string, name: string): string | null {
  const type = String(modelType || '').toLowerCase();
  if (!NAME_OWNERS.has(type)) return null;
  const found = NAME_FAMILIES.find((f) => f.test.test(String(name || '').trim()));
  return found && found.family !== type ? found.family : null;
}
