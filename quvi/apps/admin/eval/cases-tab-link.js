/**
 * Eval Cases 탭은 마지막으로 본 거르기로 돌아간다 — web_quvi 는 그 목록 주소를 탭마다 sessionStorage 에 두었고(eval-filters.js 가
 * 쓰고 eval-ui-helpers.js 의 restoreCasesTabLink 가 읽었다), 앱 문서는 저장소가 없어(sandbox) 이 module 에 둔다 — 이 문서가 사는
 * 동안 남는다. 두 탭이 서로의 거르기를 덮지 않는 것은 같다(탭마다 문서가 따로다).
 */
const CASES_PATH = '/admin/eval/cases';

let remembered = '';

/** 목록 주소의 query(`?…`, 연 것 없이) — 빈 글이면 잊는다. */
export function rememberCasesAddress(query) {
    remembered = query || '';
}

export function rememberedCasesAddress() {
    return remembered;
}

/** 그 화면의 Eval Cases 탭 링크를 마지막으로 본 목록으로 — Eval Runs·Eval Run 화면이 설 때마다 부른다. */
export function restoreCasesTabLink(root) {
    const tab = root && root.querySelector('.tabs a.tabs__tab[href^="' + CASES_PATH + '"]');
    if (tab) tab.setAttribute('href', CASES_PATH + remembered);
}
