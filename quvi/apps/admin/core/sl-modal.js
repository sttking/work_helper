/**
 * SL Modal — reusable programmatic modal builder. web_quvi semantic-layer/core/sl-modal.js 의 사본.
 * 기존 admin CSS 를 그대로 쓴다: .modal, .modal--hidden, .modal__container 등.
 */
import { SG } from './sg-ui.js';
import { SG_ICONS } from './sg-icons.js';
import { SemanticLayerAPI } from './sl-api.js';
import { closeOnBackdrop } from '../shared/modal-close.js';

var modalCounter = 0;

function buildFieldHtml(field, data) {
    var val = (data && data[field.name] != null) ? data[field.name] : (field.value != null ? field.value : '');
    var id = 'gm-field-' + field.name;
    var readonly = field.readonly ? ' readonly' : '';
    var disabled = field.disabled ? ' disabled' : '';
    var placeholder = field.placeholder ? ' placeholder="' + SG.esc(field.placeholder) + '"' : '';
    // 설명은 라벨 뒤 i 로 간다. 눈에 남기는 것: `hintShown` 이 붙은 hint(경고·못 누르는 이유·지금 상태),
    // 함수형 hint(입력마다 다시 그리는 미리보기라 가려 두면 쓸모가 없다), 그리고 `notice`.
    var shown = field.hintShown || typeof field.hint === 'function';
    var tip = field.hint && !shown ? tipHtml(field, val) : '';
    var lines = field.hint && shown
        ? '<div class="modal__hint" id="' + id + '-hint">' + SG.esc(hintText(field, val)) + '</div>'
        : '';
    if (field.notice) {
        lines += '<div class="modal__hint" id="' + id + '-notice">' + SG.esc(field.notice) + '</div>';
    }
    var hint = lines;
    if (field.type === 'checkbox') {
        var checked = val ? ' checked' : '';
        // 눈에 남는 줄이 붙으면 한 겹 감싼다 — --checkbox 는 flex 라 같은 층에 두면 설명이 체크박스 옆에 붙는다.
        var html = hint ? '<div class="modal__field">' : '';
        html += '<div class="' + (hint ? '' : 'modal__field ') + 'modal__field--checkbox">';
        var checkLabel = '<label class="modal__label" for="' + id + '">' + SG.esc(field.label || field.name) + '</label>';
        html += tip ? '<div class="info-tip-head">' + checkLabel + tip + '</div>' : checkLabel;
        html += '<label class="toggle__switch"><input type="checkbox" class="toggle__input" id="' + id
            + '" name="' + SG.esc(field.name) + '"' + checked + disabled + '>'
            + '<span class="toggle__track"></span><span class="toggle__thumb"></span></label>';
        html += '</div>';
        return hint ? html + hint + '</div>' : html;
    }

    var html = '<div class="modal__field">';
    var label = '<label class="modal__label" for="' + id + '">' + SG.esc(field.label || field.name) + '</label>';
    html += tip ? '<div class="info-tip-head">' + label + tip + '</div>' : label;

    switch (field.type) {
        case 'select':
            html += '<select id="' + id + '" name="' + SG.esc(field.name) + '" class="select--dark"' + disabled + '>';
            if (field.options) {
                for (var i = 0; i < field.options.length; i++) {
                    var opt = field.options[i];
                    var optVal = typeof opt === 'object' ? opt.value : opt;
                    var optLabel = typeof opt === 'object' ? opt.label : opt;
                    var sel = String(optVal) === String(val) ? ' selected' : '';
                    html += '<option value="' + SG.esc(optVal) + '"' + sel + '>' + SG.esc(optLabel) + '</option>';
                }
            }
            html += '</select>';
            break;
        // 같은 목록에서 <b>여럿을 순서대로</b> 고르는 자리. 한 칸은 단일 select 와 같은 컨트롤이고,
        // 칸이 늘 뿐이다 — 둘이 같은 일(이 표의 컬럼 고르기)이라 모양도 같아야 한다. 저장 형태는
        // 쉼표로 이은 한 문자열이고, 순서는 칸 순서다(위에서 아래).
        case 'selectlist':
            var picked = String(val || '').split(',')
                .map(function (v) { return v.trim(); })
                .filter(function (v) { return v; });
            if (!picked.length) picked = [''];
            html += '<div class="modal__picklist" data-picklist="' + SG.esc(field.name) + '">';
            for (var m = 0; m < picked.length; m++) {
                html += pickRowHtml(field, picked[m], disabled, m === 0 ? id : null);
            }
            html += '</div>';
            if (!field.disabled) {
                html += '<button type="button" class="button button--dark button--xs modal__picklist-add"'
                    + ' data-picklist-add="' + SG.esc(field.name) + '">'
                    + SG.esc(field.addLabel || I18n.t('semantic_layer.modal.addRow')) + '</button>';
            }
            break;
        case 'textarea':
            var taCls = 'textarea--dark' + (field.className ? ' ' + field.className : '');
            html += '<textarea id="' + id + '" name="' + SG.esc(field.name) + '" class="' + taCls + '" rows="3"' + readonly + disabled + placeholder + '>' + SG.esc(val) + '</textarea>';
            break;
        default:
            // datalist 는 후보를 보여줄 뿐 자유 입력을 막지 않는다 — 후보 0개인 첫 입력도 그대로 된다.
            var listId = field.datalist && field.datalist.length ? id + '-list' : null;
            var listAttr = listId ? ' list="' + listId + '"' : '';
            html += '<input type="text" id="' + id + '" name="' + SG.esc(field.name) + '" class="input--dark" value="' + SG.esc(val) + '"' + readonly + disabled + placeholder + listAttr + '>';
            if (listId) {
                html += '<datalist id="' + listId + '">';
                for (var d = 0; d < field.datalist.length; d++) {
                    html += '<option value="' + SG.esc(field.datalist[d]) + '"></option>';
                }
                html += '</datalist>';
            }
            break;
    }

    html += hint;
    html += '</div>';
    return html;
}

function tipHtml(field, value) {
    return window.InfoTip.html(hintText(field, value));
}

function hintText(field, value) {
    return (typeof field.hint === 'function' ? field.hint(value) : field.hint) || '';
}

/**
 * `selectlist` 의 한 칸 — 단일 select 와 <b>같은 컨트롤</b>에 지우기 버튼만 붙는다. 칸이 하나뿐이면
 * 지우기가 없다: 마지막 칸을 지우면 고를 자리 자체가 사라진다(비우는 것은 빈 값을 고르는 일이다).
 */
function pickRowHtml(field, value, disabled, id) {
    var html = '<div class="modal__picklist-row">';
    html += '<select' + (id ? ' id="' + id + '"' : '')
        + ' class="select--dark modal__picklist-select"' + disabled + '>';
    html += '<option value="">' + SG.esc(field.emptyLabel || I18n.t('semantic_layer.modal.none')) + '</option>';
    var options = field.options || [];
    for (var i = 0; i < options.length; i++) {
        var opt = options[i];
        var optVal = typeof opt === 'object' ? opt.value : opt;
        var optLabel = typeof opt === 'object' ? opt.label : opt;
        var sel = String(optVal) === String(value) ? ' selected' : '';
        html += '<option value="' + SG.esc(optVal) + '"' + sel + '>' + SG.esc(optLabel) + '</option>';
    }
    html += '</select>';
    if (!field.disabled) {
        html += '<button type="button" class="button button--dark button--xs modal__picklist-del"'
            + ' title="' + I18n.t('semantic_layer.modal.remove') + '">' + SG_ICONS.x + '</button>';
    }
    html += '</div>';
    return html;
}

/** 칸이 하나뿐이면 지우기 버튼을 감춘다 — 마지막 칸은 비울 수는 있어도 없앨 수는 없다. */
function syncPicklist(list) {
    var rows = list.querySelectorAll('.modal__picklist-row');
    rows.forEach(function (row) {
        var del = row.querySelector('.modal__picklist-del');
        if (del) del.hidden = rows.length <= 1;
    });
}

function collectFormData(container, fields) {
    var data = {};
    for (var i = 0; i < fields.length; i++) {
        var f = fields[i];
        if (f.type === 'selectlist') {
            var list = container.querySelector('[data-picklist="' + f.name + '"]');
            data[f.name] = !list ? '' : Array.prototype.map
                .call(list.querySelectorAll('.modal__picklist-select'),
                    function (sel) { return sel.value.trim(); })
                .filter(function (v) { return v; })
                .join(',');
            continue;
        }
        var el = container.querySelector('[name="' + f.name + '"]');
        if (!el) continue;
        if (f.type === 'checkbox') {
            data[f.name] = el.checked;
        } else {
            data[f.name] = el.value;
        }
    }
    return data;
}

export const SlModal = {
    /**
     * @param opts.fields `[{name, label, type, options, readonly, value, disabled}]`
     *   `type: 'selectlist'` 는 `select` 를 칸마다 반복해 여럿을 순서대로 고르고, 쉼표로 이은 한
     *   문자열로 모인다 — 칸 하나는 `type: 'select'` 와 같은 컨트롤이다. 칸을 더하는 버튼의 이름은
     *   `addLabel` 로 부르는 쪽이 준다: 무엇에 더하는 것인지는 이 컴포넌트가 아는 사실이 아니고,
     *   여기서 이름을 정하면 그 자리의 어휘가 아닌 말이 화면에 선다
     *   `hint` 는 라벨 뒤 i 아이콘 설명(평문). `hintShown: true` 면 입력칸 아래에 눈에 남긴다 — 경고·못 누르는 이유·
     *   지금 상태용. 현재값을 받아 문자열을 내는 함수형 hint 는 입력마다 다시 그려야 하므로 늘 눈에 남는다.
     *   `notice` 는 i 설명과 따로 입력칸 아래에 눈에 남기는 평문 한 덩어리(경고·상태)
     *   `datalist` 는 text 입력의 후보 목록일 뿐 자유 입력은 그대로다
     * @param opts.extraAction `{label, title, run}` — 부속 행위 버튼. `run` 이 끝나도 모달은 닫히지 않는다
     * @param opts.data   edit 모드의 기존 값 — 필드별로 `data[name]` 을 초기값으로 쓴다
     * @param opts.attach `function(modal)` — 칸 말고 덧붙일 판이 있으면 여기서 붙인다. 칸의 처음 값은 이것이 돌아온 뒤에 잡는다.
     *   그 판에 고친 것이 있는지를 답하는 함수를 돌려주면 닫기가 칸과 함께 묻는다
     * @param opts.size   `'lg'` 만 의미가 있다(그 외는 기본 폭)
     *
     * ⚠️ `onSave`/`onDelete` 는 Promise 를 반환해야 한다 — resolve 해야 모달이 닫힌다.
     * reject 하면 모달을 열어둔 채 `err.message` 를 모달 안의 오류 줄에 띄우고 버튼을 다시 활성화한다
     * (`err.notified` 면 경고가 이미 떴으니 사유 없이 남는다). `err.field` 가 칸 이름이면 그 칸에 테두리를 두르고 초점을 옮기며,
     * 그 칸에 글이 들어오면 테두리와 오류 줄을 함께 걷는다.
     * 즉 실패를 삼키면(catch 후 resolve) 저장이 안 됐는데 닫힌다. `onSave` 가 false 로 resolve 하면 말없이 열려 있다 —
     * 부른 쪽이 물은 확인(이름 바꾸기의 연쇄 등)을 사람이 물렸을 때다.
     *
     * 닫기(Esc·X·취소·배경)는 연 때의 칸 값(덧붙인 판 포함)에서 하나라도 바뀌었으면 버릴지 먼저 묻는다. 배경은 누름과 뗌이 둘 다 배경일 때만 닫기다.
     */
    show: function (opts) {
        modalCounter++;
        var modalId = 'graphModal' + modalCounter;

        var sizeClass = opts.size === 'lg' ? ' modal__container--lg' : '';

        var fieldsHtml = '';
        if (opts.fields) {
            for (var i = 0; i < opts.fields.length; i++) {
                fieldsHtml += buildFieldHtml(opts.fields[i], opts.data);
            }
        }

        var footerHtml = '<div class="modal__footer">';
        if (opts.onDelete) {
            footerHtml += '<button type="button" class="button button--dark button--sm gm-delete-btn" title="' + I18n.t('semantic_layer.common.delete') + '">' + SG_ICONS.trash + ' ' + I18n.t('semantic_layer.common.delete') + '</button>';
        }
        // 저장도 삭제도 아닌 부속 행위 하나 — 누르면 돌고 모달은 열린 채로 남는다.
        if (opts.extraAction) {
            footerHtml += '<button type="button" class="button button--dark button--sm gm-extra-btn" title="'
                + SG.esc(opts.extraAction.title || opts.extraAction.label) + '">'
                + SG.esc(opts.extraAction.label) + '</button>';
        }
        // 거절 줄은 단추와 같은 줄에 선다 — 본문 끝에 두면 줄이 서고 걷힐 때마다 저장 단추가 움직여, 사유를 읽고 고쳐 다시
        // 누르는 자리가 비어 버린다.
        footerHtml += '<p class="gm-save-error" role="alert" hidden></p>';
        footerHtml += '<div class="modal__footer-right">';
        footerHtml += '<button type="button" class="button button--dark button--sm gm-cancel-btn" title="' + I18n.t('semantic_layer.common.cancel') + '">' + SG_ICONS.x + ' ' + I18n.t('semantic_layer.common.cancel') + '</button>';
        footerHtml += '<button type="button" class="button button--primary button--sm gm-save-btn" title="' + I18n.t('semantic_layer.common.save') + '">' + SG_ICONS.check + ' ' + I18n.t('semantic_layer.common.save') + '</button>';
        footerHtml += '</div></div>';

        var modal = document.createElement('div');
        modal.id = modalId;
        modal.className = 'modal modal--app';
        modal.innerHTML =
            '<div class="modal__container' + sizeClass + '">' +
                '<div class="modal__header">' +
                    '<h3 class="modal__title">' + SG.esc(opts.title || I18n.t('semantic_layer.common.edit')) + '</h3>' +
                    '<button type="button" class="modal__close gm-cancel-btn">&times;</button>' +
                '</div>' +
                '<div class="modal__body">' + fieldsHtml + '</div>' +
                footerHtml +
            '</div>';

        document.body.appendChild(modal);

        // selectlist 의 칸 추가·삭제 — 행이 동적이라 위임으로 받는다.
        modal.querySelectorAll('[data-picklist]').forEach(syncPicklist);
        modal.addEventListener('click', function (e) {
            var addBtn = e.target.closest('.modal__picklist-add');
            if (addBtn) {
                var name = addBtn.getAttribute('data-picklist-add');
                var list = modal.querySelector('[data-picklist="' + name + '"]');
                var field = (opts.fields || []).filter(function (f) { return f.name === name; })[0];
                if (list && field) {
                    list.insertAdjacentHTML('beforeend', pickRowHtml(field, '', ''));
                    syncPicklist(list);
                }
                return;
            }
            var delBtn = e.target.closest('.modal__picklist-del');
            if (delBtn) {
                var row = delBtn.closest('.modal__picklist-row');
                var owner = row && row.parentNode;
                if (owner && owner.querySelectorAll('.modal__picklist-row').length > 1) {
                    owner.removeChild(row);
                    syncPicklist(owner);
                }
            }
        });

        var attachedChanged = opts.attach && opts.attach(modal);
        var snapshot = function () { return JSON.stringify(collectFormData(modal, opts.fields || [])); };
        var initial = snapshot();
        // 저장·삭제·버릴지 묻는 동안은 닫지 않는다 — 도는 저장을 두고 닫으면 그 결과를 볼 자리가 없다.
        var busy = false;
        var dismiss = async function () {
            if (busy) return;
            if (snapshot() !== initial || (attachedChanged && attachedChanged())) {
                busy = true;
                try {
                    if (!await ConfirmDialog.discard()) return;
                } finally {
                    busy = false;
                }
            }
            SlModal.hide(modal);
        };

        modal.querySelectorAll('.gm-cancel-btn').forEach(function (btn) {
            btn.addEventListener('click', dismiss);
        });

        // 거절된 저장의 사유는 모달 안에 둔다 — 저절로 사라지는 toast 면 친 값을 든 채 남은 창에서 왜 안 됐는지를 다시 볼 수 없다.
        // class 는 띄울 때만 단다: `.alert` 의 display 가 hidden 을 이긴다.
        var saveError = modal.querySelector('.gm-save-error');
        var setSaveError = function (text) {
            saveError.textContent = text || '';
            saveError.className = 'gm-save-error' + (text ? ' alert alert--compact alert--error modal__footer-alert' : '');
            saveError.hidden = !text;
        };
        // 오류가 짚은 칸 — 그 칸을 고치기 시작하면 사유가 해소된 것이라 칸의 표시와 오류 줄을 함께 걷는다.
        var errorField = null;
        var clearFieldError = function () {
            var el = errorField && modal.querySelector('[name="' + errorField + '"]');
            if (el) {
                el.removeAttribute('aria-invalid');
                var group = el.closest('.modal__field');
                if (group) group.classList.remove('modal__field--error');
                setSaveError(null);
            }
            errorField = null;
        };
        modal.addEventListener('input', function (e) {
            if (errorField && e.target.getAttribute('name') === errorField) clearFieldError();
        });

        var saveBtn = modal.querySelector('.gm-save-btn');
        saveBtn.addEventListener('click', async function () {
            if (busy) return;
            var formData = collectFormData(modal, opts.fields || []);
            setSaveError(null);
            clearFieldError();
            busy = true;
            Loading.button(saveBtn, true);
            try {
                if (await opts.onSave(formData) !== false) {
                    SlModal.hide(modal);
                    return;
                }
            } catch (err) {
                if (!err.notified) setSaveError(I18n.t('semantic_layer.modal.error', err.message));
                var bad = err.field && modal.querySelector('[name="' + err.field + '"]');
                if (bad) {
                    errorField = err.field;
                    bad.setAttribute('aria-invalid', 'true');
                    var badGroup = bad.closest('.modal__field');
                    if (badGroup) badGroup.classList.add('modal__field--error');
                    bad.focus();
                }
            }
            busy = false;
            Loading.button(saveBtn, false);
        });

        // Bind extra action — 결과를 사용자에게 보이고 모달은 닫지 않는다.
        if (opts.extraAction) {
            var extraBtn = modal.querySelector('.gm-extra-btn');
            extraBtn.addEventListener('click', async function () {
                Loading.button(extraBtn, true);
                try {
                    await opts.extraAction.run();
                } catch (err) {
                    if (!err.notified) SemanticUtils.showAlert(I18n.t('semantic_layer.modal.error', err.message), 'error');
                } finally {
                    Loading.button(extraBtn, false);
                }
            });
        }

        // Bind delete
        if (opts.onDelete) {
            var deleteBtn = modal.querySelector('.gm-delete-btn');
            deleteBtn.addEventListener('click', async function () {
                if (busy) return;
                busy = true;
                try {
                    if (!await ConfirmDialog.show(I18n.t(SemanticLayerAPI.onMain() ? 'semantic_layer.modal.deleteConfirmNewBranch' : 'semantic_layer.modal.deleteConfirm'), { danger: true })) return;
                    Loading.button(deleteBtn, true);
                    await opts.onDelete();
                    SlModal.hide(modal);
                } catch (err) {
                    if (!err.notified) SemanticUtils.showAlert(I18n.t('semantic_layer.common.deleteFailed', err.message), 'error');
                } finally {
                    busy = false;
                    Loading.button(deleteBtn, false);
                }
            });
        }

        closeOnBackdrop(modal, dismiss);

        // 위에 뜬 창(확인·Branch)이나 칸(자동완성)이 먼저 먹은 Esc 는 이 창의 것이 아니다.
        var escHandler = function (e) {
            if (e.key !== 'Escape' || e.defaultPrevented) return;
            e.preventDefault();
            dismiss();
        };
        modal.__escHandler = escHandler;
        document.addEventListener('keydown', escHandler);

        // 함수형 hint — 입력에 맞춰 다시 그린다. textContent 인 이유: 사용자가 친 값이 그대로 섞인다.
        (opts.fields || []).forEach(function (f) {
            if (typeof f.hint !== 'function') return;
            var input = modal.querySelector('[name="' + f.name + '"]');
            var hintEl = modal.querySelector('#gm-field-' + f.name + '-hint');
            if (!input || !hintEl) return;
            input.addEventListener('input', function () {
                hintEl.textContent = hintText(f, input.value);
            });
        });

        // Bind onChange callbacks for fields that have them
        if (opts.fields) {
            for (var fi = 0; fi < opts.fields.length; fi++) {
                var field = opts.fields[fi];
                if (field.onChange) {
                    (function (f) {
                        var el = modal.querySelector('[name="' + f.name + '"]');
                        if (el) {
                            el.addEventListener('change', function () {
                                f.onChange(el.value, modal);
                            });
                        }
                    })(field);
                }
            }
        }

        // 열자마자 치는 글이 뒤의 연 단추로 가지 않도록 첫 칸에 초점을 둔다.
        var firstField = (opts.fields || [])[0];
        var firstEl = firstField && modal.querySelector('[name="' + firstField.name + '"]');
        if (firstEl && !firstField.readonly && !firstField.disabled) firstEl.focus();

        return modal;
    },

    hide: function (modal) {
        if (modal && modal.__escHandler) {
            document.removeEventListener('keydown', modal.__escHandler);
        }
        // 부른 쪽이 붙인 SQL 편집기(expression·join) — 떼지 않으면 Monaco model 이 다음 attach 때까지 남는다.
        if (modal && modal.__sqlExpr && modal.__sqlExpr.dispose) modal.__sqlExpr.dispose();
        if (modal && modal.parentNode) {
            modal.parentNode.removeChild(modal);
        }
    },

    updateSelectOptions: function (modal, fieldName, options, selectedValue) {
        var select = modal.querySelector('[name="' + fieldName + '"]');
        if (!select) return;
        select.innerHTML = '';
        for (var i = 0; i < options.length; i++) {
            var opt = options[i];
            var optVal = typeof opt === 'object' ? opt.value : opt;
            var optLabel = typeof opt === 'object' ? opt.label : opt;
            var option = document.createElement('option');
            option.value = optVal;
            option.textContent = optLabel;
            if (selectedValue && String(optVal) === String(selectedValue)) {
                option.selected = true;
            }
            select.appendChild(option);
        }
    }
};
