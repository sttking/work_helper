/**
 * Query Guard 화면의 지금 자리 — 주소가 정본이고 S 는 그것을 읽어 둔 것이다. 탭 모듈은 S 를 읽고 go() 로만 옮긴다.
 * 다시 그리는 일은 entry(query-guard.js)가 onAddressChange 로 건 함수 하나가 한다.
 *
 * 주소는 web_quvi 와 같은 꼴(`/admin/query-guard?tab=…&state=…&sql=…&db=…`)이고 자리만 다르다 — 브라우저 주소가 아니라 앱의
 * frame-history 에 산다. 뒤로·앞으로 가기는 화면 고르기(core/screens.js)가 이 화면의 pop 으로 넘기고, 그 pop 이 reread 한다.
 */
import { frameLocation, frameHistory } from '../../core/frame-history.js';
import { parseAddress, address, hasFormerTab } from './query-guard-address.js';

const PATH = '/admin/query-guard';

export const S = parseAddress(frameLocation.search);

let listener = null;

export function onAddressChange(fn) { listener = fn; }

// 화면 안의 링크도 path 를 든다 — `?…` 만이면 frame 밖의 문서 주소로 풀린다. 보조키로 누른 링크는 화면 고르기가 받는다.
export function href(patch) {
    return PATH + address(S, patch);
}

/** 주소를 다시 읽는다 — 화면이 설 때와 같은 화면 안의 뒤로 가기에. 옛 탭 이름의 주소는 읽은 상태로 고쳐 적는다. */
export function reread() {
    Object.assign(S, parseAddress(frameLocation.search));
    if (hasFormerTab(frameLocation.search)) frameHistory.replaceState(null, '', href());
}

/** push 는 뒤로 가기로 돌아올 자리를 남긴다(탭·조건·page·상세를 고른 것). 고쳐 적기만 할 때는 replace 다. */
export function go(patch, push) {
    const target = href(patch);
    if (push) frameHistory.pushState(null, '', target); else frameHistory.replaceState(null, '', target);
    Object.assign(S, parseAddress(frameLocation.search));
    if (listener) listener();
}

/** 주소만 고친다 — 다시 그리지 않는다(상세 창이 닫힌 뒤 sql 을 걷을 때, 범위 밖 page 를 끝에 붙일 때). */
export function setAddress(patch) {
    frameHistory.replaceState(null, '', href(patch));
    Object.assign(S, parseAddress(frameLocation.search));
}

/** 보조키 없는 왼쪽 클릭만 화면 안에서 받는다 — 보조키를 단 클릭은 링크 그대로 둔다(앱에서는 화면 고르기가 같은 frame 에서 연다). */
export function plainClick(e) {
    return e.button === 0 && !e.metaKey && !e.ctrlKey && !e.shiftKey && !e.altKey;
}

/**
 * 이 화면이 서 있는가 — web_quvi 는 page 를 떠나면 이 화면의 타이머·키 처리가 함께 사라졌다. 앱은 다른 화면으로 옮겨도 모듈이 남으므로
 * 화면 뿌리가 감춰졌으면 아무것도 하지 않는다.
 */
export function onScreen() {
    const root = typeof document !== 'undefined' && document.getElementById('query-guard-pool-content');
    return !root || !root.hidden;
}
