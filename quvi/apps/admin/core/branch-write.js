/**
 * main 위의 첫 저장 — "이 변경을 어느 Branch 에 담을까" 를 묻고 그 Branch 를 세운다. web_quvi common/branch-fork.js·branch-write.js 의
 * 사본이고, 다른 것은 둘이다.
 *  - 묻는 때: web_quvi 는 quvi-data 가 main 쓰기를 거절한 뒤 물었다. 앱의 쓰기는 MCP 로 가고, MCP 는 main 쓰기를 거절하지 않고 서버가
 *    이름을 지어 Branch 를 판다 — 사람에게 보이지 않는 전환이다. 그래서 화면이 main 위라는 것을 알 때 보내기 전에 묻는다.
 *  - 선택지: 「새 Branch 를 만들고 저장」 하나다. 「이미 만들어 둔 내 Branch 로 이동」은 연결을 다른 Branch 로 옮기는 일인데, MCP 는
 *    그것을 도구로 받지 않는다(사람의 `branch` 명령만 옮긴다).
 * 만들기는 CreateBranch 도구다 — main 에서 열고 연결을 그리로 옮긴다.
 *
 * 계약: 결과의 끝에 서버가 그 쓰기가 떨어진 Branch 를 말하면(core/sl-api.js) 그것을 지금 Branch 로 삼고 onFork 손잡이를 부른다 —
 * 화면이 main 인 줄 몰랐는데 서버가 판 경우도 거기서 따라간다.
 */
import { SemanticLayerAPI, onWrite } from './sl-api.js';
import { confirmDiscard, esc } from '../shared/ops-common.js';
import { closeOnBackdrop } from '../shared/modal-close.js';

export const CANCELLED = 'BRANCH_FORK_CANCELLED';

// 지금 연결이 선 version — version/version-bar.js 가 읽어 심는다. 모르면 main 이 아닌 것으로 둔다: 묻지 않고 보내면 서버가 판다.
var current = { versionId: null, branchName: null, isMain: false };
var forkHandlers = [];
var inFlight = null;

export function setCurrent(v) {
    current = { versionId: v.versionId == null ? null : v.versionId, branchName: v.branchName || null, isMain: !!v.isMain };
}

export function currentBranch() {
    return current;
}

/** 판 Branch 로 화면을 옮기는 손잡이 — 쓰기가 새 Branch 에 앉은 뒤 한 번 불린다. */
export function onFork(handler) {
    forkHandlers.push(handler);
}

function notifyFork(branch) {
    forkHandlers.forEach(function (handler) {
        try {
            var r = handler(branch);
            if (r && typeof r.catch === 'function') r.catch(function (err) { console.warn('[BranchWrites] onFork handler failed:', err); });
        } catch (err) {
            console.warn('[BranchWrites] onFork handler failed:', err);
        }
    });
}

function render(suggested) {
    var html = '<div class="modal modal--app modal--scroll modal--rise" role="dialog" aria-modal="true" aria-labelledby="bfdTitle">'
        + '<div class="modal__container">'
        + '<div class="modal__header">'
        + '<h3 class="modal__title" id="bfdTitle">' + esc(I18n.t('sl_version.fork.title')) + '</h3>'
        + '<button type="button" class="modal__close" data-bfd-close aria-label="' + esc(I18n.t('ops.cancel')) + '">&times;</button>'
        + '</div>'
        + '<div class="modal__body">'
        + '<p class="form__hint">' + esc(I18n.t('sl_version.fork.lead')) + '</p>'
        + '<div class="choice-list" role="radiogroup">'
        + '<label class="choice-list__item">'
        + '<input type="radio" class="choice-list__input" name="bfdChoice" value="__new__" checked>'
        + '<span class="choice-list__mark"></span>'
        + '<span class="choice-list__text">'
        + '<span class="choice-list__title">' + esc(I18n.t('sl_version.fork.createTitle')) + '</span>'
        + '<span class="choice-list__meta">' + esc(I18n.t('sl_version.fork.createMeta')) + '</span>'
        + '</span></label>'
        + '<div class="choice-list__more"><div class="choice-list__more-body">'
        + '<div class="form__group">'
        + '<label class="form__label" for="bfdName">' + esc(I18n.t('sl_version.fork.branchName')) + '</label>'
        + '<input type="text" class="form__input" id="bfdName" autocomplete="off" spellcheck="false" value="' + esc(suggested) + '">'
        + '</div>'
        + '<div class="form__group">'
        + '<label class="form__label" for="bfdMessage">' + esc(I18n.t('sl_version.fork.message')) + '</label>'
        + '<input type="text" class="form__input" id="bfdMessage" autocomplete="off" placeholder="' + esc(I18n.t('sl_version.panel.changesPlaceholder')) + '">'
        + '</div>'
        + '</div></div>'
        + '</div>'
        + '</div>'
        + '<div class="modal__footer">'
        + '<div class="alert alert--error alert--compact modal__footer-alert" role="alert" data-bfd-error hidden><span class="alert__message"></span></div>'
        + '<div class="modal__footer-right">'
        + '<button type="button" class="button button--dark button--sm" data-bfd-close>' + esc(I18n.t('ops.cancel')) + '</button>'
        + '<button type="button" class="button button--primary button--sm" data-bfd-primary>' + esc(I18n.t('sl_version.fork.createAndSave')) + '</button>'
        + '</div>'
        + '</div>'
        + '</div></div>';
    var wrap = document.createElement('div');
    wrap.innerHTML = html;
    return wrap.firstElementChild;
}

/** 대화상자만 — 사람의 결정까지 기다린다. 만들기는 창 안에서 돌리고 실패하면 사유를 보이며 열어 둔다. */
function ask(opts) {
    var root = render(opts.suggested || '');
    var returnFocus = document.activeElement;
    document.body.appendChild(root);

    var nameInput = root.querySelector('#bfdName');
    var messageInput = root.querySelector('#bfdMessage');
    var primary = root.querySelector('[data-bfd-primary]');
    var errorBox = root.querySelector('[data-bfd-error]');
    var openingName = nameInput.value;
    var openingMessage = messageInput.value;
    var busy = false;
    // 한글 조합 중 Enter 는 글자를 확정하는 키다 — 제출로 받으면 마지막 글자가 빠진 이름으로 만들어진다. isComposing 만으로는
    // 모자란다: Safari 는 compositionend 를 keydown 보다 먼저 보내 그 Enter 의 isComposing 이 false 로 온다.
    var composing = false;
    var composedAt = 0;
    root.addEventListener('compositionstart', function () { composing = true; });
    root.addEventListener('compositionend', function () { composing = false; composedAt = Date.now(); });
    var imeEnter = function (e) { return composing || e.isComposing || e.keyCode === 229 || Date.now() - composedAt < 100; };

    function showError(msg) {
        errorBox.querySelector('.alert__message').textContent = msg;
        errorBox.hidden = false;
    }

    return new Promise(function (resolve) {
        var done = false;
        function close(result) {
            if (done) return;
            done = true;
            document.removeEventListener('keydown', onKey, true);
            root.classList.add('modal--closing');
            var removed = false;
            var remove = function () {
                if (removed) return;
                removed = true;
                root.remove();
                if (returnFocus && typeof returnFocus.focus === 'function') returnFocus.focus();
            };
            root.querySelector('.modal__container').addEventListener('animationend', remove, { once: true });
            setTimeout(remove, 260); // 애니메이션이 꺼진 환경에서도 지운다
            resolve(result);
        }
        // 만들기가 도는 동안의 닫기 손짓은 듣지 않는다 — 닫아도 서버는 Branch 를 만들고, 그 답은 이미 닫힌 창에 닿아
        // 사람은 취소한 줄 안다.
        async function dismiss() {
            if (busy) return;
            if (nameInput.value !== openingName || messageInput.value !== openingMessage) {
                busy = true;
                try {
                    if (!await confirmDiscard()) return;
                } finally {
                    busy = false;
                }
            }
            close(null);
        }

        async function submit() {
            if (busy) return;
            var name = nameInput.value.trim();
            if (!name) {
                showError(I18n.t('sl_version.fork.nameRequired'));
                nameInput.focus();
                return;
            }
            busy = true;
            errorBox.hidden = true;
            Loading.button(primary, true);
            try {
                close({ created: await opts.onCreate(name, messageInput.value.trim()) });
            } catch (err) {
                showError(err && err.message ? err.message : String(err));
            } finally {
                busy = false;
                Loading.button(primary, false);
            }
        }

        // 이 창은 저장하던 편집 창 위에 뜬다 — 먹은 키를 흘리면 같은 Esc 가 아래 편집 창까지 닫는다.
        function onKey(e) {
            if (e.key === 'Escape') {
                e.preventDefault();
                e.stopPropagation();
                dismiss();
            } else if (e.key === 'Enter' && !imeEnter(e) && e.target.tagName !== 'BUTTON') {
                e.preventDefault();
                e.stopPropagation();
                submit();
            } else if (e.key === 'Tab') {
                // 포커스를 창 안에 가둔다 — 뒤 화면의 편집 창으로 새면 그 저장이 이 결정과 엇갈린다.
                var f = Array.from(root.querySelectorAll('input, button'))
                    .filter(function (n) { return !n.disabled && n.offsetParent !== null && !(n.type === 'radio' && !n.checked); });
                if (!f.length) return;
                var first = f[0];
                var last = f[f.length - 1];
                if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
                else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
            }
        }

        root.querySelectorAll('[data-bfd-close]').forEach(function (b) { b.addEventListener('click', dismiss); });
        closeOnBackdrop(root, dismiss);
        primary.addEventListener('click', submit);
        document.addEventListener('keydown', onKey, true);

        nameInput.focus();
        if (typeof nameInput.select === 'function') nameInput.select();
    });
}

function cancelled() {
    var err = new Error(I18n.t('sl_version.fork.cancelled'));
    err.code = CANCELLED;
    // 경고는 여기서 띄웠다 — 받는 쪽은 `notified` 를 보고 오류를 다시 띄우지 않는다.
    err.notified = true;
    return err;
}

/**
 * 한 저장이 쓰기를 여럿 내보내면(Semantic Column 의 칸·Masking·열 이름) 첫 쓰기가 연 대화상자의 답을 나머지가 같이 쓴다.
 * → 만든 Branch({ branchName }) 또는 null(사람이 닫았다 — 경고는 여기서 띄웠다).
 */
export function forkOnFirstWrite() {
    if (inFlight) return inFlight;
    inFlight = (async function () {
        try {
            // web_quvi 는 이름을 제안받아 채웠다 — 그 제안을 읽는 도구가 없어 web_quvi 가 제안을 못 받았을 때처럼 빈 칸으로 묻는다.
            var answer = await ask({
                suggested: '',
                onCreate: function (name, message) { return SemanticLayerAPI.createBranch(name, message); }
            });
            if (!answer) {
                SemanticUtils.showAlert(I18n.t('sl_version.fork.cancelled'), 'warning');
                return null;
            }
            var data = answer.created || {};
            // 연결이 이미 Branch 위였으면 만들지 않고 그 이름을 말한다 — 그것이 지금 Branch 다.
            var branch = { versionId: null, branchName: data.branch || null };
            current = { versionId: null, branchName: branch.branchName, isMain: false };
            SemanticUtils.showAlert(I18n.t('sl_version.fork.created', branch.branchName || ''), 'success');
            notifyFork(branch);
            return branch;
        } finally {
            inFlight = null;
        }
    })();
    return inFlight;
}

// 쓰기 앞: 화면이 main 위면 Branch 부터. 쓰기 뒤: 서버가 말한 Branch 가 지금 것과 다르면 그리로 옮긴다.
onWrite(async function () {
    if (!current.isMain) return;
    if (!await forkOnFirstWrite()) throw cancelled();
}, function (landed) {
    // 방금 만든 Branch 의 첫 쓰기 — 만들기는 이름만 말했으니 versionId 를 여기서 채운다.
    if (!current.isMain && current.versionId == null && landed.name && landed.name === current.branchName) {
        current.versionId = landed.versionId;
        return;
    }
    var moved = landed.versionId != null && String(landed.versionId) !== String(current.versionId);
    var named = landed.name && landed.name !== current.branchName;
    if (!moved && !named && !current.isMain) return;
    current = { versionId: landed.versionId, branchName: landed.name || null, isMain: false };
    notifyFork({ versionId: landed.versionId, branchName: landed.name || null });
});
