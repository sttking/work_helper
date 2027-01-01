// 프로브 패널의 DOM 접근 소품 — 검색·실측·차단 기준 세 모듈이 같은 입력칸을 본다.
export function probeEl(id) { return document.getElementById(id); }

export function currentProbeSql() {
    return (probeEl('probe-sql').value || '').trim();
}
