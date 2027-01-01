// web_quvi shared-js/unsaved-guard.js 의 사본. 앱 안의 화면 이동(core/screens.js)도 이것을 거친다.
/**
 * 저장하지 않은 변경을 두고 화면을 떠나기 전에 묻는다 — admin part 와 chat part 가 같은 파일 하나를 쓴다. 화면마다
 * 따로 두면 어느 화면은 묻고 어느 화면은 말없이 버리고, Branch 전환·로그아웃처럼 셸이 하는 이동은 화면의 편집을 모른다.
 *
 * <p>앱 안의 이동(화면 안 이동·Branch 전환·로그아웃·언어 바꾸기)은 서버에 무엇이든 보내기 <b>전에</b> 앱 확인창으로
 * 무엇을 잃는지 말하고 묻는다. 새로고침·탭 닫기는 브라우저 자기 확인창이다 — 그 자리에서는 페이지가 창을 띄울 수 없고,
 * 문구도 브라우저가 정한다.
 *
 * <p>계약:
 * <ul>
 *   <li>{@code register(owner, isDirty, label)} 의 isDirty 는 화면이 보이는 것이 저장된 것과 <b>다른 동안만</b> 참이다 —
 *       손댄 적이 있다는 것만으로 참이면 저장한 뒤에도, 되돌려 놓은 뒤에도 묻는다. label 은 문자열이거나 그것을
 *       돌려주는 함수(제목이 바뀌는 화면).</li>
 *   <li>사람이 이미 동의한 이동은 {@link UnsavedGuard#leaveAgreed} 를 부른 뒤 떠난다 — 안 부르면 브라우저 확인창이 한 번 더 뜬다.</li>
 *   <li>확인창은 그 part 의 ConfirmDialog 다. admin part 는 전역 {@code ConfirmDialog} 를 그대로 쓰고, ES module 로만 있는
 *       chat part 는 {@code useDialog} 로 건넨다.</li>
 * </ul>
 */
(function () {
    var owners = new Map();
    var agreed = false;
    var dialog = null;

    function t() {
        return window.I18n ? window.I18n.t.apply(null, arguments) : arguments[0];
    }

    function dirtyOf(owner) {
        var out = [];
        owners.forEach(function (entry, key) {
            if (owner !== undefined && owner !== null && key !== owner) return;
            var dirty;
            // 한 화면의 판정이 던지면 묻는 쪽으로 센다 — 묻지 않는 쪽으로 세면 그 버그가 편집을 말없이 버리고,
            // 던진 채로 두면 로그아웃·Branch 전환이 통째로 멈춘다.
            try { dirty = !!entry.isDirty(); } catch (e) { dirty = true; }
            if (dirty) out.push(entry);
        });
        return out;
    }

    function labelOf(entry) {
        var label = typeof entry.label === 'function' ? entry.label() : entry.label;
        return label || t('shared.unsaved.unnamed');
    }

    function show(message, opts) {
        if (dialog) return dialog(message, opts);
        return window.ConfirmDialog.show(message, opts);
    }

    var UnsavedGuard = {
        register: function (owner, isDirty, label) {
            owners.set(owner, { isDirty: isDirty, label: label });
        },

        unregister: function (owner) {
            owners.delete(owner);
        },

        /** {@code owner} 를 주면 그 화면만, 안 주면 등록된 전부를 본다. */
        any: function (owner) {
            return dirtyOf(owner).length > 0;
        },

        /**
         * 떠나도 되는가 — 잃을 것이 없으면 묻지 않고 true. {@code owner} 를 주면 그 화면의 것만 묻는다(화면 안 이동은 그
         * 화면의 편집만 버린다). 동의해도 떠남을 표시하지 않는다: 화면 안 이동은 페이지가 남는다.
         */
        confirmLeave: function (owner) {
            var dirty = dirtyOf(owner);
            if (!dirty.length) return Promise.resolve(true);
            return Promise.resolve(show(t('shared.unsaved.body', dirty.map(labelOf).join(', ')), {
                title: t('shared.unsaved.title'),
                confirmLabel: t('shared.unsaved.discard'),
                cancelLabel: t('shared.unsaved.stay'),
                danger: true
            })).then(function (ok) { return ok === true; });
        },

        /**
         * 잃을 것이 없으면 {@code go} 를 곧바로(같은 틱에) 부르고, 있으면 동의한 뒤에만 부른다. 셸의 손잡이는 이쪽을 쓴다 —
         * 묻지 않을 때까지 한 틱 늦추면 그 사이 누른 것이 두 번 나간다.
         */
        afterConfirm: function (go, owner) {
            if (!UnsavedGuard.any(owner)) { go(); return; }
            UnsavedGuard.confirmLeave(owner).then(function (ok) { if (ok) go(); });
        },

        /**
         * 열린 편집 창의 고친 값을 버릴지 그 part 의 확인창으로 묻는다 — 버리기를 고르면 true. 두 part 가 같이 쓰는 셸의
         * 창(사용자 모달)은 어느 part 의 ConfirmDialog 도 직접 부를 수 없어 여기를 거친다.
         */
        confirmDiscard: function () {
            return Promise.resolve().then(function () {
                return show(t('common.discard.message'), {
                    danger: true,
                    confirmLabel: t('common.discard.confirm'),
                    cancelLabel: t('common.discard.keep')
                });
            }).then(function (ok) { return ok === true; });
        },

        leaveAgreed: function () {
            agreed = true;
        },

        navigate: function (href) {
            UnsavedGuard.afterConfirm(function () {
                agreed = true;
                window.location.href = href;
            });
        },

        useDialog: function (fn) {
            dialog = fn;
        }
    };

    window.addEventListener('beforeunload', function (e) {
        if (agreed || !UnsavedGuard.any()) return;
        e.preventDefault();
        e.returnValue = '';
    });
    // 뒤로가기 캐시로 되살아난 페이지는 아직 떠나지 않은 페이지다 — 지난 동의가 남으면 다음 떠남을 묻지 않는다.
    window.addEventListener('pageshow', function () { agreed = false; });

    window.UnsavedGuard = UnsavedGuard;
})();
