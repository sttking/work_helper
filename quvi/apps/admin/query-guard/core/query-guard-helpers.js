/**
 * Query Guard core — 공용 포맷/escape/fetch 헬퍼. 모든 탭 모듈이 공유.
 */
import { queryGuardRequest } from '../../core/query-guard-api.js';

export function escapeHtml(s) {
    return DOMUtils.escapeHtml(s);
}

export function fmtDateTime(s) {
    return s ? TimeText.text(s) : '—';
}

/**
 * web_quvi 의 `/api/query-guard/*` 호출 — 앱에서는 같은 주소·method·본문을 operator tool 로 보낸다(core/query-guard-api.js).
 * → web_quvi REST 의 `data`. 실패는 서버(도구)의 말을 message 로 단 Error 다.
 */
export async function fetchJson(url, opts) {
    return queryGuardRequest(url, opts);
}

/** 파일 본문(FormData) — 앱에서는 frame 이 파일의 첫 열을 읽어 보낸다(core/query-guard-api.js). */
export function postForm(url, form) {
    return fetchJson(url, { method: 'POST', body: form });
}
