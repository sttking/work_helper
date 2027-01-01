/**
 * 앱 안의 화면 고르기 — web_quvi 에서 따로 선 페이지들을 한 문서에 두고, 주소의 path 로 하나만 세운다. 주소는 frame-history 에
 * 살고 모양은 web_quvi 와 같다(`/admin/eval/cases/7?run=…`). 화면과 그 문(역할)은 registry.js 의 것이다.
 *
 * web_quvi 의 문과 같이: 그 사람에게 닫힌 화면의 주소는 열리는 첫 화면으로 옮기고 왜 왔는지를 한 번 알린다(AuthRejectionHandler ·
 * access-denied-notice.js). 모르는 주소는 말없이 첫 화면이다.
 *
 * 계약: `/admin/` 로 시작하는 링크는 frame 을 떠나지 않고 이 모듈이 옮긴다 — frame 에는 그 주소의 페이지가 없다. 탐색기의 `?…`
 * 링크는 탐색기가 옮긴다(explorer/sl-explorer.js).
 */
import { frameHistory, frameLocation, onFramePop } from './frame-history.js';

var screens = [];
var shown = null;
var here = '';
var options = null;
var started = false;

function addressNow() {
    return frameLocation.pathname + frameLocation.search + frameLocation.hash;
}

function screenFor(path) {
    for (var i = 0; i < screens.length; i++) if (screens[i].match(path)) return screens[i];
    return null;
}

// 모듈은 처음 설 때 한 번 싣고 한 번 잇는다.
function ready(screen) {
    if (!screen.ready) {
        screen.ready = screen.load().then(function (module) {
            if (module.mount) module.mount();
            return module;
        });
    }
    return screen.ready;
}

function roleNames(roles) {
    var names = [];
    roles.forEach(function (code) {
        var key = 'shared.accessDenied.role.' + code;
        if (I18n.has(key)) names.push(I18n.t(key));
    });
    if (names.length === 0) return I18n.t('shared.accessDenied.landed');
    return names.length === 1
        ? I18n.t('shared.accessDenied.needsRole', names[0])
        : I18n.t('shared.accessDenied.needsAnyRole', names.join(', '));
}

function show() {
    var path = frameLocation.pathname;
    var next = screenFor(path);
    if (!next || !options.opens(next.gate)) {
        var landing = options.landing();
        if (next && window.SemanticUtils) {
            var off = options.closedWords ? options.closedWords(next.gate) : null;
            SemanticUtils.showAlert(off || roleNames(options.gateRoles(next.gate)), 'warning', 6000);
        }
        // 열 수 있는 화면이 하나도 없다 — 앱이 보이는 사람에게는 없는 일이다(manifest 의 needs 가 화면 문의 합이다).
        if (!landing) return Promise.resolve();
        frameHistory.replaceState(null, '', landing);
        path = landing;
        next = screenFor(landing);
    }
    screens.forEach(function (s) {
        var node = document.getElementById(s.root);
        if (node) node.hidden = s !== next;
    });
    if (options.onShow) options.onShow(path);
    shown = next;
    here = addressNow();
    return ready(next).then(function (module) { return module.open(); });
}

/** 주소로 옮긴다 — 화면이 서고 그 화면이 주소를 읽는다. 뒤로 가기는 앞의 주소로 돌아온다. */
export function navigate(href) {
    frameHistory.pushState(null, '', href);
    return show();
}

/** 지금 주소를 갈아 적고 옮긴다 — 옛 주소가 새 자리로 갈 때(web_quvi 의 redirect). 뒤로 가기는 옛 주소로 돌아오지 않는다. */
export function redirect(href) {
    frameHistory.replaceState(null, '', href);
    return show();
}

// 뒤로·앞으로 가기 — 다른 화면이면 그 화면을 세우고, 같은 화면이면 그 화면이 주소를 다시 읽는다(web_quvi 의 popstate).
function onPop() {
    var next = screenFor(frameLocation.pathname);
    if (next && next === shown && next.ready) {
        return next.ready.then(function (module) {
            here = addressNow();
            return module.pop ? module.pop() : module.open();
        });
    }
    var left = here;
    // 화면을 옮기면 열린 편집을 잃는다 — 머물기를 고르면 떠나온 주소를 다시 얹는다.
    if (window.UnsavedGuard && window.UnsavedGuard.any()) {
        return window.UnsavedGuard.confirmLeave().then(function (ok) {
            if (ok) return show();
            frameHistory.pushState(null, '', left);
        });
    }
    return show();
}

function onClick(ev) {
    if (ev.defaultPrevented || ev.button !== 0) return;
    var a = ev.target.closest && ev.target.closest('a[href]');
    if (!a) return;
    var href = a.getAttribute('href');
    if (!href || href.indexOf('/admin/') !== 0) return;
    // 새 탭·새 창도 frame 밖에 그 페이지가 없다 — 같은 화면에서 연다.
    ev.preventDefault();
    // 화면을 옮기면 열린 편집(Semantic Context)을 잃는다 — web_quvi 는 페이지를 떠날 때 물었다.
    if (window.UnsavedGuard) window.UnsavedGuard.afterConfirm(function () { navigate(href); });
    else navigate(href);
}

export const Screens = {
    /**
     * @param opts `{ screens, opens(gate), gateRoles(gate), closedWords(gate), landing(), onShow(path) }` — `screens` 는 `{ gate, root,
     *             match(path), load() }` 들, `landing()` 은 그 사람에게 열리는 첫 화면의 주소(없으면 null). `closedWords` 는 역할이 아니라
     *             배포에서 꺼져 닫힌 문이면 그 까닭의 문장(아니면 null) — 없으면 역할로 알린다. 처음 설 화면은 지금 주소의 것이다.
     */
    start: function (opts) {
        options = opts;
        screens = opts.screens.map(function (s) { return Object.assign({}, s); });
        shown = null;
        if (!started) {
            started = true;
            document.addEventListener('click', onClick);
            onFramePop(function () { return onPop(); });
        }
        // 첫 화면의 주소를 frame 의 history 에도 심는다 — 뒤로 가기가 여기로 돌아왔을 때 읽을 것이 있다.
        if (!frameLocation.pathname) {
            var landing = opts.landing();
            if (landing) frameHistory.replaceState(null, '', landing);
        }
        return show();
    },
    current: function () { return shown; },
    /** 지금 화면을 처음부터 다시 연다 — 연결의 Branch 가 바뀌어 화면이 든 것이 모두 옛 version 의 것일 때(web_quvi 는 페이지를 다시 읽었다). */
    reopen: function () { return started && shown ? show() : Promise.resolve(); },
    /** 이 앱에 그 주소의 화면이 있는가 — 옮겨 오지 않은 화면(Trace …)으로 가는 링크를 그리지 않으려고 묻는다. 문(역할)은 재지 않는다. */
    has: function (path) { return !!screenFor(path); }
};
