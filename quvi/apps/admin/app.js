/**
 * 어드민 — web_quvi 어드민의 틀(왼쪽 레일의 운영 목록 · 위의 version 줄 · 화면 사이 링크 · 앱 안 주소와 뒤로 가기)을 세우고, 그 사람의
 * 역할에 열린 화면을 주소대로 하나 세운다. 화면 묶음은 registry.js 에 붙는다. 다른 것은 둘이다: 화면의 언어·테마·역할은 호스트가
 * 말하고(host context), 읽기와 쓰기는 호스트를 거쳐 operator tool 로 간다 — 쓰기는 부를 때마다 호스트가 사람에게 묻는다.
 */
import './shared/escape.js';
import './shared/dom-utils.js';
import { useLanguage, translate } from './shared/i18n.js';
import './shared/loading.js';
import './shared/info-tip.js';
import './shared/toast.js';
import './shared/icons.js';
import './shared/confirm-dialog.js';
import './shared/unsaved-guard.js';
import './shared/clip.js';
import './shared/time-text.js';
// Semantic Context 본문·사용자가 받은 답(markdown) 보기 — web_quvi 가 이 화면들에 싣는 marked 와 그 안전 설정 그대로. 화면 모듈보다 먼저 싣는다.
import './shared/vendor/marked.min.js';
import './shared/markdown.js';
// Eval Case 페이지의 예측 SQL 을 web_quvi 처럼 정리해 보인다 — formatter 자체는 index.html 의 classic script 다.
import './shared/sql-format.js';
import './core/sg-sql-highlight.js';
import { connect, notify, onNotification } from './host.js';
import { followAddress } from './core/app-address.js';
import { onFork } from './core/branch-write.js';
import { VersionBar } from './version/version-bar.js';
import { AppliedBar } from './operations/applied-bar.js';
import { Screens } from './core/screens.js';
import { AdminMenu, visibleRows, menuOpens } from './core/admin-menu.js';
import { TraceBadge } from './core/trace-badge.js';
import { useRoles, holdsAny } from './core/roles.js';
import { BUNDLES, GATES, MENU, MENU_CONDITIONS } from './registry.js';

// 호스트는 frame 의 높이를 앱이 말한 대로 둔다(1600px 까지). web_quvi 의 탐색기는 창 높이를 채우고 두 칸이 각자 스크롤하는데,
// 앱은 콘솔 창의 높이를 모른다 — 화면 높이에서 콘솔의 머리줄·앱 머리·여백 몫을 뺀 만큼을 청한다.
var CONSOLE_CHROME_PX = 240;
var MIN_HEIGHT_PX = 480;
var MAX_HEIGHT_PX = 1600;

function applyContext(context) {
    if (context.theme !== undefined) document.documentElement.dataset.theme = context.theme;
}

function frameHeight() {
    var room = (window.screen && window.screen.availHeight) || 0;
    return Math.min(MAX_HEIGHT_PX, Math.max(MIN_HEIGHT_PX, room - CONSOLE_CHROME_PX));
}

// 화면이 그 사람에게 열리는가 — web_quvi 의 `can.<줄 이름>`. 표에 없는 줄은 닫혀 있다.
function opens(gate) {
    return !!GATES[gate] && holdsAny(GATES[gate]);
}

onNotification('ui/notifications/host-context-changed', applyContext);

connect(location.hash, { name: 'admin', version: '1' }).then(function (context) {
    useLanguage(context.lang);
    useRoles(context.roles);
    applyContext(context);
    document.getElementById('slNav').setAttribute('aria-label', I18n.t('semantic_layer.explorer.nav.label'));
    document.body.hidden = false;
    notify('ui/notifications/size-changed', { height: frameHeight() });
    translate(document);
    // 레일을 잴 동안에도 그 주소의 줄이 선다 — 안 그러면 Resources 화면을 열 때 Branch 고르기가 잠깐 비친다.
    AppliedBar.show(String(context.address || '').split(/[?#]/)[0]);
    // 지금 Branch 는 어느 화면으로 들어와도 읽어 둔다. 줄은 Resources 화면에서만 서지 않는다(operations/applied-bar.js).
    VersionBar.load();
    // 레일은 Universe 의 설정이 다시 닫는 줄까지 잰 뒤 그린다 — web_quvi 는 서버가 그 설정을 읽고 레일을 그렸다.
    return menuOpens(MENU, opens, MENU_CONDITIONS).then(function (shown) {
        AdminMenu.mount(MENU, shown);
        TraceBadge.start();
        followAddress(context.address, notify);
        return Screens.start({
            screens: BUNDLES.reduce(function (all, b) { return all.concat(b.screens); }, []),
            // 배포에서 꺼진 기능의 화면은 그 주소에서도 닫힌다 — 역할이 아니라 꺼져 있다는 문장으로 알린다.
            opens: function (gate) { return opens(gate) && !shown.closed.has(gate); },
            gateRoles: function (gate) { return GATES[gate] || []; },
            closedWords: function (gate) { return shown.closed.has(gate) ? I18n.t(shown.closed.get(gate)) : null; },
            landing: function () {
                var first = visibleRows(MENU, shown)[0];
                return first ? first.path : null;
            },
            onShow: function (path) {
                VersionBar.note(null);
                AdminMenu.markActive(path);
                AppliedBar.show(path);
            }
        });
    });
});

// main 위의 쓰기가 Branch 에 앉은 뒤 — 줄을 다시 읽는다(Semantic Layer 화면은 줄의 바뀜을 듣고 다시 연다).
onFork(function () {
    return VersionBar.refresh();
});
