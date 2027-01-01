/**
 * web_quvi semantic-layer/core/sl-wrapping.js 의 사본.
 *
 * Wrapping marker — Semantic Table·Semantic Column 편집 모달의 name 칸 아래 표시.
 */

// 비운 칸은 물리 이름으로 저장되므로 wrapping 이 아니다. 물리 이름이 없는(새로 만드는) 항목에는 비교할 대상이 없다.
// 입력마다 다시 그리는 함수형 hint 로 쓴다.
export function wrappingHint(physicalName) {
    return function (logicalName) {
        var logical = (logicalName || '').trim();
        return physicalName && logical && logical !== physicalName ? I18n.t('semantic_layer.common.wrappingApplied') : '';
    };
}
