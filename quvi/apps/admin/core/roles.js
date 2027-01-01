/**
 * 그 사람의 역할 — 호스트가 host context 의 `roles` 로 말한다(제품이 싣는 앱에만). 메뉴 줄·화면·단추를 web_quvi 가
 * 역할로 가리던 대로 가리는 데만 쓴다: 도구는 서버가 그 사람으로 다시 판정하므로 여기서 틀려도 열리는 것은 없다.
 *
 * 계약: 호스트가 `roles` 를 말하지 않았으면 모른다 — 그때는 아무것도 가리지 않는다(다 세우고 서버가 거절한다). 이 앱이 보이는
 * 사람은 manifest 의 `needs` 가운데 한 역할을 가졌으니, 모를 때 다 세우는 것이 다 감추는 것보다 덜 틀린다.
 */

export const SYSTEM_ADMIN = 'SYSTEM_ADMIN';
export const ACCESS_ADMIN = 'ACCESS_ADMIN';
export const UNIVERSE_ADMIN = 'UNIVERSE_ADMIN';
export const SL_EDITOR = 'SL_EDITOR';
export const SL_APPROVER = 'SL_APPROVER';
export const SL_MAINTAINER = 'SL_MAINTAINER';
export const AUDITOR = 'AUDITOR';

/** Semantic Layer 역할의 사다리 — 낮은 단계부터(web_quvi Roles.SL_LADDER). */
export const SL_LADDER = [SL_EDITOR, SL_APPROVER, SL_MAINTAINER];

// null: 모른다.
var held = null;

/**
 * 가진 역할에 Semantic Layer 사다리의 아래 단계를 더한 것 — web_quvi 가 문·메뉴·단추를 판정하던 집합(Roles.expand). quring 의
 * `needs` 는 역할에 등급을 두지 않으므로 사다리는 앱 안에서만 편다.
 */
export function expand(roles) {
    var out = [];
    (roles || []).forEach(function (r) { if (out.indexOf(r) < 0) out.push(r); });
    for (var i = SL_LADDER.length - 1; i >= 0; i--) {
        if (out.indexOf(SL_LADDER[i]) >= 0) {
            SL_LADDER.slice(0, i + 1).forEach(function (r) { if (out.indexOf(r) < 0) out.push(r); });
            break;
        }
    }
    return out;
}

/** host context 의 `roles` — 배열이 아니면(말하지 않았으면) 모르는 것으로 둔다. */
export function useRoles(roles) {
    held = Array.isArray(roles) ? expand(roles.filter(function (r) { return typeof r === 'string'; })) : null;
}

export function rolesKnown() {
    return held !== null;
}

/** 이 역할들 가운데 하나라도 가졌는가(사다리를 편 뒤) — 모르면 참. */
export function holdsAny(roles) {
    if (held === null) return true;
    return roles.some(function (r) { return held.indexOf(r) >= 0; });
}

/**
 * Branch 를 만들거나 그 위에 쓰는 손잡이 — web_quvi `canEditSl`. quvi 는 Editor 없는 Branch 쓰기·생성을 거절한다(운영자 역할이
 * 있어도). 사다리 위의 Approver·Maintainer 도 Editor 다.
 */
export function canEditSl() {
    return holdsAny([SL_EDITOR]);
}

/** 남의 Pull Request 를 승인·merge 하고 main 을 되돌리는 손잡이 — web_quvi `canApproveSl`(Approver, 사다리 위의 Maintainer). */
export function canApproveSl() {
    return holdsAny([SL_APPROVER]);
}

/**
 * 사람 목록(계정의 이름)을 읽는가 — web_quvi `canReadPeople`(hasUniverseAdminOrAccessAdmin). 못 읽는 사람(Auditor)에게 부르면 거절일
 * 뿐이라 부르지 않고 화면은 id 를 그린다.
 */
export function canReadPeople() {
    return holdsAny([UNIVERSE_ADMIN, SYSTEM_ADMIN, ACCESS_ADMIN]);
}
