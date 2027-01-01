/**
 * Slow Log 이 말하는 보이는 범위 — 소스마다 지금 ring 에 든 로그 이벤트 수. DOM 없이 돈다. web_quvi observability/slow-range.js 의 사본.
 *
 * 함정: 설정의 건수 상한(ring-capacity)을 범위로 적지 않는다. ring 은 글자 수 상한이 먼저 차면(긴 SQL·스택이 몰릴 때)
 * 그보다 훨씬 적게 들고 있어서, 상한을 적으면 짧은 목록이 "최근 N건 중 느린 것 없음"으로 읽힌다.
 */
export function heldText(sources) {
    return (sources || []).map(function (s) {
        return I18n.t('observability.slowLog.note.held', s.name, Number(s.lines || 0).toLocaleString());
    }).join(' · ');
}
