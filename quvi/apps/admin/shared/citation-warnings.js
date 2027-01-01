/**
 * web_quvi common/citation-warnings.js 의 사본. 다른 것: operator tool 은 경고를 종류별 객체가 아니라 서버가 지은 한 줄 글로 준다
 * — 그 글을 그대로 잇는다.
 *
 * 저장 응답의 인용 경고(`descriptionWarnings`) — 설명·주석·Skill·Memory 본문을 저장한 뒤 quvi-data 가 싣는다. 저장은 이미 끝났으므로
 * 저장했다는 말에 경고를 이어 경고 토스트 하나로 보인다. 경고가 없으면 저장했다는 말만 성공 토스트로 보인다.
 */
const SHOWN = 5;
const SUGGESTIONS = 3;
// 읽을 것이 있는 토스트 — 기본 3초로는 다 읽기 전에 닫힌다
const WARNING_MS = 12000;

function line(w) {
    if (typeof w === 'string') return w;
    switch (w.kind) {
        case 'UNCITED':
            return I18n.t('semantic_layer.citationWarning.uncited', w.text,
                (w.suggestions || []).slice(0, SUGGESTIONS).join(' / ') || '[[' + w.text + ']]');
        case 'MEMORY':
            return I18n.t('semantic_layer.citationWarning.memory', w.text);
        case 'INACTIVE':
            return I18n.t('semantic_layer.citationWarning.inactive', w.text);
        default:
            return I18n.t('semantic_layer.citationWarning.broken', w.text);
    }
}

/** 경고가 없으면 빈 문자열. `saved` 는 저장 응답의 data — null 이어도 된다. */
export function citationWarningText(saved) {
    const warnings = (saved && saved.descriptionWarnings) || [];
    if (!warnings.length) return '';
    const lines = warnings.slice(0, SHOWN).map(line);
    if (warnings.length > SHOWN) lines.push(I18n.t('semantic_layer.citationWarning.more', warnings.length - SHOWN));
    return I18n.t('semantic_layer.citationWarning.head', warnings.length, lines.join(' · '));
}

export function announceSave(saved, message) {
    if (typeof SemanticUtils === 'undefined') return;
    const warning = citationWarningText(saved);
    if (warning) SemanticUtils.showAlert(message + ' ' + warning, 'warning', WARNING_MS);
    else SemanticUtils.showAlert(message, 'success');
}
