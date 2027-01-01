/**
 * 레일 Trace 줄의 "실패가 몰리는 중" 점 — web_quvi shared-js/trace-badge.js 의 사본. 창과 임계는 서버가 정한다(켤지 말지의 기준이
 * 두 벌이 되면 화면과 목록이 서로 다른 말을 한다). 여기서 하는 일은 그 답을 점으로 옮기는 것뿐이다.
 *
 * 한 번만 읽고 말지 않는 이유: 이 점이 답하는 것은 "지금 터지는 중인가" 라, 띄워 둔 지 한 시간 된 화면의 점은 사실이 아니다. 화면이
 * 안 보일 때는 묻지 않는다. 점 요소는 레일이 Trace 줄을 그릴 때만 있으므로(그 사람에게 열린 줄), 없으면 묻지도 않는다. 실패는
 * 조용히 넘긴다 — 부가 신호 하나 때문에 토스트를 띄울 이유가 없다.
 */
import { TraceAPI } from './trace-api.js';

const REFRESH_MS = 60000;

function render(badge, spike) {
    // :empty 일 때 CSS 가 숨긴다. 몰리는 중이 아니면 비워서 점 자체를 없앤다.
    if (!spike || !spike.alerting) {
        badge.textContent = '';
        badge.removeAttribute('title');
        return;
    }
    // 점은 "볼 것이 있다" 까지만 말한다 — 폭이 0 이라 글자는 안 보이고, 몇 건인지는 툴팁이 답한다.
    badge.textContent = String(spike.errors);
    badge.setAttribute('title', I18n.t('common.traceBadge.title', spike.errors, spike.window));
}

function load() {
    const badge = document.getElementById('traceErrorBadge');
    if (!badge || document.hidden) return Promise.resolve();
    return TraceAPI.errorSpike().then(spike => render(badge, spike), () => { /* 부가 정보 — 조용히 무시 */ });
}

export const TraceBadge = {
    /**
     * 레일을 그린 뒤 한 번 부른다. → 멈추는 함수(시험이 부른다). web_quvi 의 `gnb:signals-refresh`(브라우저 알림을 켠 사람의 숨은
     * 탭)는 없다 — 앱에는 브라우저 알림이 없다.
     */
    start() {
        if (!document.getElementById('traceErrorBadge')) return () => {};
        load();
        const timer = setInterval(load, REFRESH_MS);
        // 숨은 동안 건너뛴 갱신을 돌아오는 즉시 메운다 — 안 그러면 다시 열고도 최대 1분 동안 옛 점을 본다.
        const onVisible = () => { if (!document.hidden) load(); };
        document.addEventListener('visibilitychange', onVisible);
        return () => {
            clearInterval(timer);
            document.removeEventListener('visibilitychange', onVisible);
        };
    },
    load
};
