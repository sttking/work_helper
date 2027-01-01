// web_quvi shared-js/confirm-dialog.js 의 사본.
/**
 * ConfirmDialog·PromptDialog — confirm()·prompt() 를 대신하는 Promise 창. app.js 가 싣는 ES 모듈이고, 두 객체는 window 에 선다.
 *
 * Usage:
 *   if (!await ConfirmDialog.show('삭제하시겠습니까?')) return;
 *
 *   // 사유를 함께 받는 형태 — 확인이면 문자열(빈 문자열 가능), 취소면 null 이 온다.
 *   const reason = await ConfirmDialog.show('이 구성을 뺍니다.', { reason: true });
 *   if (reason === null) return;          // 취소
 *
 *   // 여러 칸을 받는 형태 — 확인이면 {이름: 값} 객체, 취소면 null. required 칸이 비면 확인이 막힌다.
 *   const form = await ConfirmDialog.show('파일 없이 항목을 씁니다.', {
 *       fields: [{ name: 'name', label: '이름', required: true },
 *                { name: 'body', label: '본문', type: 'textarea', required: true }]
 *   });
 *
 *   // 확인이 여럿인 형태 — 누른 선택지의 value 가, 취소면 null 이 온다. Enter 로는 고르지 않는다.
 *   const how = await ConfirmDialog.show('어떻게 닫을까요?', {
 *       choices: [{ value: 'COMPLETED', label: '완료로 닫기' }, { value: 'NOT_PLANNED', label: '처리 안 함으로 닫기' }]
 *   });
 *
 *   await ConfirmDialog.show('정말 삭제하시겠습니까?', {
 *       title: '삭제 확인',
 *       confirmLabel: '삭제',
 *       cancelLabel: '취소',
 *       danger: true
 *   });
 *
 *   // 한 줄 값을 받는 형태 — 문자열, 취소면 null.
 *   const name = await PromptDialog.show('이름', { value: '', placeholder: '...' });
 */
import { closeOnBackdrop } from './modal-close.js';

(function () {
    'use strict';

    function esc(text) {
        return QuviEscape.escapeHtml(text);
    }

    function shell(title, message, bodyExtra, footer) {
        var overlay = document.createElement('div');
        overlay.className = 'confirm-dialog';
        overlay.innerHTML =
            '<div class="confirm-dialog__container">' +
                '<div class="confirm-dialog__header">' +
                    '<h3 class="confirm-dialog__title">' + esc(title) + '</h3>' +
                '</div>' +
                '<div class="confirm-dialog__body">' +
                    '<p class="confirm-dialog__message">' + esc(message) + '</p>' +
                    bodyExtra +
                '</div>' +
                '<div class="confirm-dialog__footer">' + footer + '</div>' +
            '</div>';
        document.body.appendChild(overlay);
        return overlay;
    }

    function cancelButton(label) {
        return '<button type="button" class="button button--dark button--md confirm-dialog__cancel">' + esc(label) + '</button>';
    }

    // 가장 먼저(window capture) 받는다 — 이 창은 편집 창 위에 뜨므로, 받은 Esc 를 흘리면 같은 Esc 가 아래 창까지 닫는다.
    // 연 그 keydown 에는 다시 불리지 않는다(capture 가 이미 지났다) — Enter 로 저장을 눌러 뜬 확인이 그 Enter 로 승인되지 않는다.
    // document bubble 로 받으면 둘 다 깨진다: 아래 창의 handler 가 먼저 돌고, 연 keydown 이 아직 document 에 닿기 전이라 그대로 온다.
    function open(overlay, keyHandler, onBackdrop) {
        closeOnBackdrop(overlay, onBackdrop);
        window.addEventListener('keydown', keyHandler, true);
    }

    function close(overlay, keyHandler) {
        overlay.classList.add('confirm-dialog--closing');
        overlay.addEventListener('animationend', function handler() {
            overlay.removeEventListener('animationend', handler);
            if (overlay.parentNode) overlay.parentNode.removeChild(overlay);
        });
        window.removeEventListener('keydown', keyHandler, true);
    }

    // 위에 뜬 창(자동 로그아웃 안내 등)이 이미 쓴 키다 — 그 키로 이 창이 승인·취소되지 않게.
    function takenAbove(e) {
        return e.defaultPrevented;
    }

    function swallow(e) {
        e.preventDefault();
        e.stopPropagation();
    }

    var ConfirmDialog = {
        show: function(message, opts) {
            opts = opts || {};
            return new Promise(function(resolve) {
                var title = opts.title || I18n.t('common.confirm.title');
                var confirmLabel = opts.confirmLabel || I18n.t('common.confirm.ok');
                var cancelLabel = opts.cancelLabel || I18n.t('common.cancel');
                var isDanger = opts.danger || false;
                var fields = opts.fields || null;
                var choices = opts.choices || null;

                function fieldHtml(f, index) {
                    var id = 'confirm-dialog-field-' + index;
                    var placeholder = esc(
                        f.placeholder || (f.required ? I18n.t('common.confirm.required', f.label) : f.label));
                    var input = f.type === 'textarea'
                        ? '<textarea id="' + id + '" rows="' + (f.rows || 4) + '" data-field="'
                            + esc(f.name) + '" style="width:100%;" placeholder="'
                            + placeholder + '"></textarea>'
                        : '<input id="' + id + '" type="text" data-field="'
                            + esc(f.name) + '" style="width:100%;" placeholder="'
                            + placeholder + '" />';
                    return '<div style="margin-top:8px;">'
                        + '<label for="' + id + '" style="display:block;margin-bottom:4px;">'
                        + esc(f.label) + '</label>' + input
                        + (f.hint ? '<small style="display:block;opacity:.7;margin-top:2px;">'
                            + esc(f.hint) + '</small>' : '')
                        + '</div>';
                }

                var confirmBtnClass = isDanger
                    ? 'button button--danger button--md'
                    : 'button button--dark-primary button--md';

                var overlay = shell(title, message,
                    (opts.reason
                        ? '<textarea class="confirm-dialog__reason" rows="3" '
                            + 'style="width:100%;margin-top:8px;" placeholder="'
                            + esc(opts.reasonPlaceholder || I18n.t('common.confirm.reasonRequired'))
                            + '"></textarea>'
                        : '') +
                    (fields ? fields.map(fieldHtml).join('') : ''),
                    cancelButton(cancelLabel) +
                    (choices
                        ? choices.map(function(c, i) {
                            return '<button type="button" class="' + (i === 0 ? confirmBtnClass : 'button button--secondary button--md')
                                + '" data-choice="' + i + '">'
                                + esc(c.label) + '</button>';
                        }).join('')
                        : '<button type="button" class="' + confirmBtnClass + ' confirm-dialog__confirm">' +
                            esc(confirmLabel) +
                        '</button>'));

                // reason 모드면 확인의 반환이 boolean 이 아니라 입력 문자열이다 — 취소는 계속 null.
                var reasonEl = overlay.querySelector('.confirm-dialog__reason');
                function confirmValue() {
                    if (fields) {
                        var out = {};
                        fields.forEach(function(f) {
                            var el = overlay.querySelector('[data-field="' + f.name + '"]');
                            out[f.name] = el ? el.value.trim() : '';
                        });
                        return out;
                    }
                    return reasonEl ? reasonEl.value : true;
                }
                function cancelValue() {
                    return (reasonEl || fields || choices) ? null : false;
                }
                /** required 칸이 비면 확인을 막는다 — 서버까지 갔다 오면 입력이 다 날아간다. */
                function missingRequired() {
                    if (!fields) return null;
                    for (var i = 0; i < fields.length; i++) {
                        var f = fields[i];
                        if (!f.required) continue;
                        var el = overlay.querySelector('[data-field="' + f.name + '"]');
                        if (!el || !el.value.trim()) return f;
                    }
                    return null;
                }

                function cleanup(result) {
                    close(overlay, keyHandler);
                    resolve(result);
                }

                // 사유·칸은 열 때 비어 있다 — 무엇이든 쳤으면 그 글은 확인 전엔 어디에도 없으니 버릴지 먼저 묻는다.
                var asking = false;
                function typed() {
                    var els = overlay.querySelectorAll('.confirm-dialog__reason, [data-field]');
                    for (var i = 0; i < els.length; i++) if (els[i].value) return els[i];
                    return null;
                }
                function dismiss() {
                    if (asking) return;
                    var el = typed();
                    if (!el) { cleanup(cancelValue()); return; }
                    asking = true;
                    ConfirmDialog.discard().then(function(discard) {
                        asking = false;
                        if (discard) cleanup(cancelValue());
                        else el.focus();
                    });
                }

                overlay.querySelector('.confirm-dialog__cancel').addEventListener('click', dismiss);
                overlay.querySelectorAll('[data-choice]').forEach(function(btn) {
                    btn.addEventListener('click', function() {
                        cleanup(choices[Number(btn.dataset.choice)].value);
                    });
                });
                var confirmBtn = overlay.querySelector('.confirm-dialog__confirm');
                if (confirmBtn) confirmBtn.addEventListener('click', function() {
                    var missing = missingRequired();
                    if (missing) {
                        var el = overlay.querySelector('[data-field="' + missing.name + '"]');
                        if (el) el.focus();
                        return;
                    }
                    cleanup(confirmValue());
                });

                function keyHandler(e) {
                    // 버릴지 묻는 창이 위에 떠 있다 — 이 handler 가 먼저 걸렸으니 먼저 불린다. 여기서 삼키면 그 창이 Esc·Enter 를 못 받는다.
                    if (asking) return;
                    // 사유 입력 중의 Enter 는 줄바꿈이다 — 여기서 확인으로 가로채면 못 쓴다.
                    // 선택지가 여럿이면 Enter 로 고르지 않는다 — 어느 쪽인지는 사람이 누른다.
                    var enter = e.key === 'Enter' && !reasonEl && !fields && !choices;
                    if (e.key !== 'Escape' && !enter) return;
                    if (takenAbove(e)) return;
                    swallow(e);
                    // 취소에 포커스를 둔 Enter 는 취소다 — 확인으로 받으면 취소를 고른 키보드 사용자의 삭제·버리기가 실행된다.
                    var onCancel = e.target === overlay.querySelector('.confirm-dialog__cancel');
                    if (enter && !onCancel) cleanup(confirmValue());
                    else dismiss();
                }
                open(overlay, keyHandler, dismiss);

                requestAnimationFrame(function() {
                    var focusEl = reasonEl || overlay.querySelector('[data-field]')
                        || overlay.querySelector('.confirm-dialog__confirm') || overlay.querySelector('.confirm-dialog__cancel');
                    if (focusEl) focusEl.focus();
                });
            });
        },

        /** 고친 값을 버릴지 묻는다 — 버리기를 고르면 true. 편집 창이 고친 것을 든 채 닫히려 할 때 부른다. */
        discard: function() {
            return ConfirmDialog.show(I18n.t('common.discard.message'), {
                danger: true,
                confirmLabel: I18n.t('common.discard.confirm'),
                cancelLabel: I18n.t('common.discard.keep')
            });
        }
    };

    /**
     * 한 줄 값을 받아 문자열로 resolve, 취소면 null. ConfirmDialog 와 같은 껍데기(.confirm-dialog__*)를 쓴다 — 같은 앱에서
     * 묻는 창이 둘로 보이지 않게. {@code opts.suggest} 는 늦게 오는 초안(Promise<string>) — 사람이 손대지 않은 빈 칸에만 채운다.
     * {@code opts.save} 는 (value) → 무엇이든(Promise 가능) — 저장을 창 안에서 돌리고, 끝나야 닫으며 value 로 resolve 한다. 던지면
     * 그 message 를 창 안에 띄우고 친 값을 든 채 남는다. false 를 돌려주면 말없이 남는다. 서버에 쓰는 창은 이것을 쓴다 — 닫고
     * 나서 쓰면 거절당한 값이 사람 손을 떠난 뒤다.
     */
    var PromptDialog = {
        show: function(message, opts) {
            opts = opts || {};
            return new Promise(function(resolve) {
                var title = opts.title || I18n.t('common.confirm.promptTitle');
                var confirmLabel = opts.confirmLabel || I18n.t('common.confirm.ok');
                var cancelLabel = opts.cancelLabel || I18n.t('common.cancel');

                var overlay = shell(title, message,
                    '<input type="text" class="confirm-dialog__input" autocomplete="off">' +
                    '<p class="confirm-dialog__error" role="alert" hidden></p>',
                    cancelButton(cancelLabel) +
                    '<button type="button" class="button button--dark-primary button--md confirm-dialog__confirm">' +
                        esc(confirmLabel) +
                    '</button>');
                var input = overlay.querySelector('.confirm-dialog__input');
                var errorEl = overlay.querySelector('.confirm-dialog__error');
                var confirmBtn = overlay.querySelector('.confirm-dialog__confirm');
                var saving = false;
                var asking = false;
                input.value = opts.value || '';
                var opening = input.value;
                if (opts.placeholder) input.placeholder = opts.placeholder;

                // 초안이 늦게 오는 경우(서버가 만들어 준다). 창을 열어 두고 채우는 이유는, 기다렸다
                // 열면 사람이 저장을 누른 뒤 아무 반응 없는 구간이 생기기 때문이다. 사람이 이미
                // 손댄 칸은 건드리지 않는다 — 타이핑하던 이름이 뒤늦게 지워지면 안 된다.
                if (opts.suggest && typeof opts.suggest.then === 'function') {
                    var touched = false;
                    input.addEventListener('input', function() { touched = true; });
                    opts.suggest.then(function(value) {
                        if (!value || touched || input.value) return;
                        input.value = value;
                        opening = value;
                        input.select();
                    }, function() {});
                }

                function markInvalid(message) {
                    input.classList.add('confirm-dialog__input--invalid');
                    input.setAttribute('aria-invalid', 'true');
                    errorEl.textContent = message;
                    errorEl.hidden = false;
                }

                function clearInvalid() {
                    input.classList.remove('confirm-dialog__input--invalid');
                    input.removeAttribute('aria-invalid');
                    errorEl.hidden = true;
                }

                // 고치기 시작하면 거절 표시를 거둔다 — 이미 채운 칸에 빨간 테두리가 남아 있으면 안 된다.
                input.addEventListener('input', function() {
                    if (input.classList.contains('confirm-dialog__input--invalid')) clearInvalid();
                });

                function cleanup(result) {
                    close(overlay, keyHandler);
                    resolve(result);
                }

                // 저장이 도는 동안의 닫기는 듣지 않는다 — 닫힌 뒤에 거절이 오면 알릴 자리도, 친 값도 없다.
                // 연 때와 값이 다르면 버릴지 먼저 묻는다 — 친 글은 저장 전엔 어디에도 없다. 손대지 않았으면 바로 닫는다.
                function dismiss() {
                    if (saving || asking) return;
                    if (input.value === opening) { cleanup(null); return; }
                    asking = true;
                    ConfirmDialog.discard().then(function(discard) {
                        asking = false;
                        if (discard) cleanup(null);
                        else input.focus();
                    });
                }

                function accept() {
                    if (saving) return;
                    var value = input.value.trim();
                    // 빈 값으로 확인은 취소가 아니다 — 창을 닫지 않고 입력칸에 되돌린다. 눌림이 먹지 않은 것으로
                    // 읽히지 않게 칸 테두리와 사유로 알린다.
                    // 비우는 것이 곧 지우는 뜻인 칸(opts.allowEmpty)만 빈 문자열로 닫는다.
                    if (!value && !opts.allowEmpty) {
                        markInvalid(I18n.t('common.confirm.nameRequired'));
                        input.focus();
                        return;
                    }
                    if (!opts.save) { cleanup(value); return; }
                    saving = true;
                    Loading.button(confirmBtn, true);
                    clearInvalid();
                    Promise.resolve().then(function() { return opts.save(value); }).then(function(outcome) {
                        if (outcome !== false) cleanup(value);
                    }, function(e) {
                        errorEl.textContent = e && e.message ? e.message : String(e);
                        errorEl.hidden = false;
                        input.focus();
                    }).then(function() {
                        saving = false;
                        Loading.button(confirmBtn, false);
                    });
                }

                overlay.querySelector('.confirm-dialog__cancel')
                    .addEventListener('click', dismiss);
                confirmBtn.addEventListener('click', accept);

                function keyHandler(e) {
                    // 버릴지 묻는 창이 위에 떠 있다 — 이 handler 가 먼저 걸렸으니 먼저 불린다. 여기서 삼키면 그 창이 Esc·Enter 를 못 받는다.
                    if (asking) return;
                    if (takenAbove(e)) return;
                    if (e.key === 'Escape') {
                        swallow(e);
                        dismiss();
                    }
                    // Enter 는 입력칸 안에서만 확인으로 친다 — 버튼에 포커스가 있을 땐 그 버튼이 처리한다.
                    if (e.key === 'Enter' && !e.isComposing && document.activeElement === input) {
                        swallow(e);
                        accept();
                    }
                }
                open(overlay, keyHandler, dismiss);

                requestAnimationFrame(function() { input.focus(); input.select(); });
            });
        }
    };

    window.ConfirmDialog = ConfirmDialog;
    window.PromptDialog = PromptDialog;
})();
