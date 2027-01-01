/**
 * i 아이콘 설명(info-tip) — markup 을 내는 helper 와, 한 번 걸어 두는 위임 핸들러.
 *
 * <p>계약: 본문은 읽기 전용이다 — 링크·button·입력을 넣지 않는다(hover 말풍선은 포인터가 건너가기 어렵다).
 * `html(text)` 는 text 를 이스케이프하고, `htmlRaw(markup)` 는 번역 파일에서 온 신뢰된 markup(`<code>` 따위)만
 * 받는다 — 사용자 입력을 넣지 않는다. 라벨 안이 아니라 <b>라벨 바로 뒤 형제</b>로 둔다(`<label>` 안의 button 은
 * 라벨이 가리키는 컨트롤이 될 수 있다).
 *
 * <p>I18n(shared-js/i18n.js)과 QuviEscape(shared-js/escape.js)가 먼저 실려야 한다.
 */
(function () {
    var ICON = '<svg viewBox="0 0 20 20" aria-hidden="true"><circle cx="10" cy="10" r="8.25" fill="none" stroke="currentColor" stroke-width="1.5"/>'
        + '<rect x="9.25" y="8.75" width="1.5" height="5.25" rx=".75" fill="currentColor"/><circle cx="10" cy="6.25" r="1" fill="currentColor"/></svg>';
    var HAS_POPOVER = typeof HTMLElement !== 'undefined' && typeof HTMLElement.prototype.showPopover === 'function';
    var seq = 0;
    var current = null;
    var hideTimer = null;
    var lastDownInTip = false;

    function esc(value) {
        return QuviEscape.escapeHtml(value);
    }

    function htmlRaw(markup) {
        var id = 'infoTip' + (++seq);
        return '<span class="info-tip">'
            + '<button type="button" class="info-tip__btn" aria-label="' + esc(window.I18n.t('common.infoTip.label'))
            + '" aria-describedby="' + id + '" aria-expanded="false">' + ICON + '</button>'
            + '<span class="info-tip__pop" id="' + id + '" role="tooltip"' + (HAS_POPOVER ? ' popover="manual"' : '') + '>'
            + markup + '</span></span>';
    }

    function html(text) {
        return htmlRaw(esc(text));
    }

    function isShown(pop) {
        return HAS_POPOVER ? pop.matches(':popover-open') : pop.classList.contains('is-open');
    }

    function place(tip) {
        var btn = tip.querySelector('.info-tip__btn');
        var pop = tip.querySelector('.info-tip__pop');
        var r = btn.getBoundingClientRect();
        var p = pop.getBoundingClientRect();
        var gap = 8;
        var edge = 8;
        var top = r.bottom + gap;
        // 아래가 모자라고 위에 자리가 있으면 위로
        if (top + p.height > window.innerHeight - edge && r.top - gap - p.height > edge) top = r.top - gap - p.height;
        // 화면 끝에서는 안쪽으로
        var left = Math.min(Math.max(r.left + r.width / 2 - p.width / 2, edge), window.innerWidth - p.width - edge);
        pop.style.top = top + 'px';
        pop.style.left = left + 'px';
    }

    function open(tip, pinned) {
        clearTimeout(hideTimer);
        if (current && !current.isConnected) current = null;   // 다시 그려지며 사라진 것
        if (current && current !== tip) close(current);
        var pop = tip.querySelector('.info-tip__pop');
        if (!isShown(pop)) {
            if (HAS_POPOVER) pop.showPopover(); else pop.classList.add('is-open');
        }
        tip.querySelector('.info-tip__btn').setAttribute('aria-expanded', 'true');
        if (pinned) tip.dataset.pinned = '';
        place(tip);
        current = tip;
    }

    function close(tip) {
        var pop = tip.querySelector('.info-tip__pop');
        if (isShown(pop)) {
            if (HAS_POPOVER) pop.hidePopover(); else pop.classList.remove('is-open');
        }
        tip.querySelector('.info-tip__btn').setAttribute('aria-expanded', 'false');
        delete tip.dataset.pinned;
        if (current === tip) current = null;
    }

    // 포인터가 i 에서 말풍선으로 건너가는 동안 닫히지 않게 잠깐 미룬다.
    function closeLater(tip) {
        if ('pinned' in tip.dataset) return;
        hideTimer = setTimeout(function () { close(tip); }, 120);
    }

    function tipOf(e) {
        return e.target && e.target.closest ? e.target.closest('.info-tip') : null;
    }

    document.addEventListener('pointerover', function (e) {
        var tip = tipOf(e);
        if (tip && e.pointerType === 'mouse') open(tip, false);   // 터치는 click 으로만
    });
    document.addEventListener('pointerout', function (e) {
        var tip = tipOf(e);
        if (tip && e.pointerType === 'mouse' && !tip.contains(e.relatedTarget)) closeLater(tip);
    });
    document.addEventListener('pointerdown', function (e) {
        lastDownInTip = !!tipOf(e);
    }, true);
    document.addEventListener('focusin', function (e) {
        var tip = tipOf(e);
        if (tip && e.target.matches(':focus-visible')) open(tip, false);
    });
    document.addEventListener('focusout', function (e) {
        var tip = tipOf(e);
        if (!tip || tip.contains(e.relatedTarget)) return;
        if (!e.relatedTarget && lastDownInTip) return;           // 말풍선 글을 드래그해 고르는 중
        close(tip);
    });
    document.addEventListener('click', function (e) {
        var tip = tipOf(e);
        if (tip && e.target.closest('.info-tip__btn')) {
            e.preventDefault();
            e.stopPropagation();
            if ('pinned' in tip.dataset) close(tip); else open(tip, true);
        } else if (current && !tip) {
            close(current);
        }
    }, true);
    document.addEventListener('keydown', function (e) {
        if (e.key === 'Escape' && current) close(current);
    });
    window.addEventListener('scroll', function () { if (current && current.isConnected) place(current); }, true);
    window.addEventListener('resize', function () { if (current && current.isConnected) place(current); });

    window.InfoTip = { html: html, htmlRaw: htmlRaw };
})();
