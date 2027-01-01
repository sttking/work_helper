/**
 * 로딩·진행 표시를 그리는 유일한 자리 — 화면은 이 markup 을 손으로 쓰지 않는다.
 * 문구는 「Loading…」(불러오기)·「Running…」(누른 일) 둘이고, text 는 진행 수·개수·기다리는 사정을 실을 때만 넘긴다.
 * 짧은 일의 깜빡임은 CSS(shared-css/loading.css)가 300ms 지연으로 막는다.
 */
(function () {
    'use strict';

    function esc(s) { return globalThis.QuviEscape.escapeHtml(s); }

    function label(opts) {
        if (opts && opts.text) return opts.text;
        return window.I18n.t(opts && opts.running ? 'common.running' : 'common.loading');
    }

    // opts: { running?: boolean, text?: string, inline?: boolean, center?: boolean } — text 는 escape 한다.
    // 줄은 그 자리의 text-align 을 따른다. center 는 자리가 정렬을 정하지 않는데 가운데에 세울 때만.
    // inline 은 글줄 안의 숫자 자리처럼 문장을 끊으면 안 되는 곳 — 스피너만 서고 문구는 읽는 사람에게만 간다.
    function html(opts) {
        var spinner = '<span class="spinner spinner--sm" aria-hidden="true"></span>';
        if (opts && opts.inline) {
            return '<span class="loading-status loading-status--inline" role="status" aria-label="' + esc(label(opts)) + '">'
                + spinner + '</span>';
        }
        return '<div class="loading-status' + cls(opts) + '" role="status">' + spinner
            + '<span data-loading-text>' + esc(label(opts)) + '</span></div>';
    }

    function cls(opts) {
        return opts && opts.center ? ' loading-status--center' : '';
    }

    function rowHtml(colspan, opts) {
        return '<tr class="loading-row"><td colspan="' + Number(colspan) + '">' + html(opts) + '</td></tr>';
    }

    function into(target, opts) {
        if (target) target.innerHTML = html(opts);
    }

    // 진행 수가 바뀔 때. 다시 그리면 300ms 지연이 매번 다시 걸려 줄이 깜빡이므로, 이미 선 줄은 글만 바꾼다.
    function update(target, opts) {
        if (!target) return;
        var live = target.querySelector('[data-loading-text]');
        if (live) live.textContent = label(opts);
        else into(target, opts);
    }

    // 로딩 표시가 있던 자리를 그대로 오류 한 줄로 바꿀 때. detail 은 escape 한다.
    function failHtml(detail, opts) {
        var head = window.I18n.t('common.loadFailed');
        return '<div class="loading-status loading-status--failed' + cls(opts) + '" role="alert">'
            + esc(detail ? head + ': ' + detail : head) + '</div>';
    }

    function setBusy(btn, on) {
        if (on) {
            if (!btn.classList.contains('button--busy')) btn.dataset.busyWasDisabled = btn.disabled ? '1' : '';
            btn.classList.add('button--busy');
            btn.disabled = true;
            btn.setAttribute('aria-busy', 'true');
        } else if (btn.classList.contains('button--busy')) {
            btn.classList.remove('button--busy');
            btn.disabled = btn.dataset.busyWasDisabled === '1';
            delete btn.dataset.busyWasDisabled;
            btn.removeAttribute('aria-busy');
        }
    }

    // busy 가 Promise 면 끝날 때 되돌리고 그 Promise 를 그대로 돌려준다. boolean 이면 그대로 켜고 끈다.
    // 문자열로 다시 그리는 버튼은 이 함수 대신 class="button--busy" 와 disabled 를 markup 에 함께 단다.
    function button(btn, busy) {
        if (!btn) return busy;
        if (busy && typeof busy.then === 'function') {
            setBusy(btn, true);
            return Promise.resolve(busy).finally(function () { setBusy(btn, false); });
        }
        setBusy(btn, !!busy);
        return busy;
    }

    window.Loading = { html: html, rowHtml: rowHtml, into: into, update: update, failHtml: failHtml, button: button };
})();
