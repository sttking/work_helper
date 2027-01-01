/**
 * 화면의 주소 — web_quvi 는 브라우저 주소(`location`·`history`)에 두지만 앱은 이 모듈에 둔다. 주소 모양
 * (`/admin/mcp-events?q=…#subscriptions`, 탐색기의 `?table=…`)은 같고 자리만 다르다. 뒤로·앞으로 가기는 web_quvi 처럼 앱 안의
 * 주소를 걷는다: 옮길 때마다 frame 의 history 에 항목 하나를 쌓고(주소는 항목의 state 에), 브라우저가 그 항목으로 돌아오면
 * {@link onFramePop} 의 손잡이를 부른다. 앱 안의 첫 항목에서 한 번 더 뒤로 가면 콘솔의 앞 화면이다.
 *
 * 계약: `?…`·`#…` 로 시작하는 주소는 지금 path 에 붙는다(브라우저가 상대 주소를 푸는 것과 같다). path 가 없으면 '' — 앱이 처음 여는
 * 화면이다.
 *
 * 함정: frame 의 history 에는 URL 을 주지 않는다 — 앱 문서는 sandbox 라 출처가 없어(opaque) URL 을 바꾸는 pushState 는 SecurityError
 * 다. state 만 쌓는 것은 된다.
 */
var current = { pathname: '', search: '', hash: '', state: null };
var popHandlers = [];
var moveHandlers = [];

function entry(state, url) {
    var rest = String(url || '');
    var hashAt = rest.indexOf('#');
    var hash = hashAt >= 0 ? rest.slice(hashAt) : '';
    if (hashAt >= 0) rest = rest.slice(0, hashAt);
    var searchAt = rest.indexOf('?');
    var search = searchAt >= 0 ? rest.slice(searchAt) : '';
    var path = searchAt >= 0 ? rest.slice(0, searchAt) : rest;
    // 주소가 path 없이 오면 지금 path 에 붙는다 — hash 만 바꾸면 query 도 남는다.
    var pathname = path || current.pathname;
    if (!path && searchAt < 0 && hashAt >= 0) search = current.search;
    return {
        pathname: pathname,
        search: search && search !== '?' ? search : '',
        hash: hash && hash !== '#' ? hash : '',
        state: state
    };
}

// frame 의 진짜 history — 없거나(시험) 거절하면 주소는 이 모듈에만 남고 뒤로 가기만 잃는다.
function record(method) {
    var real = typeof history !== 'undefined' ? history : null;
    if (!real || typeof real[method] !== 'function') return;
    try {
        real[method]({ appAddress: current }, '');
    } catch (e) { /* 뒤로 가기만 잃는다 */ }
}

function moved() {
    var address = current.pathname + current.search + current.hash;
    moveHandlers.forEach(function (handler) { handler(address); });
}

function onPop(ev) {
    var kept = ev && ev.state && ev.state.appAddress;
    // 앱이 쌓기 전의 항목(문서가 처음 선 자리)이면 첫 화면 — path 가 없다.
    current = kept ? Object.assign({}, kept) : { pathname: '', search: '', hash: '', state: null };
    moved();
    popHandlers.forEach(function (handler) { handler(); });
}

if (typeof window !== 'undefined' && typeof window.addEventListener === 'function') {
    window.addEventListener('popstate', onPop);
}

export const frameLocation = {
    get pathname() { return current.pathname; },
    get search() { return current.search; },
    get hash() { return current.hash; }
};

export const frameHistory = {
    get state() { return current.state; },
    pushState: function (state, title, url) { current = entry(state, url); record('pushState'); moved(); },
    replaceState: function (state, title, url) { current = entry(state, url); record('replaceState'); moved(); }
};

/** 뒤로·앞으로 가기로 주소가 바뀐 뒤 — frameLocation 은 이미 그 주소다. */
export function onFramePop(handler) {
    popHandlers.push(handler);
}

/** 주소가 바뀔 때마다(옮김·갈아 적기·뒤로·앞으로) 그 주소(`path?query#hash`, 첫 화면 앞이면 '')로 부른다 — 호스트에 알리는 자리. */
export function onFrameMove(handler) {
    moveHandlers.push(handler);
}
