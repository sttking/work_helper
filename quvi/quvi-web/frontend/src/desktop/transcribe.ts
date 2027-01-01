import { authFetch } from '../auth/token';
import { t } from '../i18n';

// 서버의 거절은 종류별로 한 문장 — web_quvi DictationController 가 quvi-data 의 상태를 가르던 것과 같은 갈래.
const REFUSALS: Record<string, Parameters<typeof t>[0]> = {
  'dictation.unavailable': 'desktop.dictate.unavailable',
  'dictation.tooLarge': 'desktop.dictate.tooLarge',
  'dictation.failed': 'desktop.dictate.notTranscribed',
  'request.invalid': 'desktop.dictate.empty',
};

/** 다시 보내도 같은 답이 올 거절 — 모델이 없다, 서버가 이 녹음을 받지 않는다. */
const FINAL = ['dictation.unavailable', 'dictation.tooLarge', 'request.invalid'];

export class DictationRefused extends Error {
  constructor(message: string, readonly final: boolean) { super(message); }
}

/** 한 조각의 답을 기다리는 상한(임의값) — 30초의 소리가 글이 되는 데는 몇 초다. 답이 없으면 실패로 보고 다시 보낸다. */
const WAIT_MS = 30_000;

/**
 * 소리 한 조각을 받아쓴다 — 본문은 소리 그대로, 형식은 `Content-Type`. 들리는 말이 없으면 빈 글. 실패는 그 까닭의 한 문장으로 던진다.
 *
 * @param verbatim 고쳐 말한 것과 군말까지 들린 그대로 — 아니면 읽기 좋게 다듬은 글
 */
export async function transcribe(sound: Blob, signal: AbortSignal, verbatim = false): Promise<string> {
  const stop = new AbortController();
  const end = () => stop.abort();
  const timer = setTimeout(end, WAIT_MS);
  signal.addEventListener('abort', end);
  try {
    const res = await authFetch(verbatim ? '/api/dictation?verbatim=true' : '/api/dictation', {
      method: 'POST',
      headers: { 'Content-Type': sound.type },
      body: sound,
      signal: stop.signal,
    });
    const body = (await res.json().catch(() => null)) as { text?: string; code?: string } | null;
    if (res.ok && body !== null) return (body.text ?? '').trim();
    const code = body?.code ?? '';
    throw new DictationRefused(t(REFUSALS[code] ?? 'desktop.dictate.notTranscribed'), FINAL.includes(code));
  } catch (e) {
    throw e instanceof DictationRefused ? e : new DictationRefused(t('desktop.dictate.notTranscribed'), false);
  } finally {
    clearTimeout(timer);
    signal.removeEventListener('abort', end);
  }
}
