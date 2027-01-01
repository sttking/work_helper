/**
 * 창을 닫는 두 손짓 — 배경 누르기와 Esc. 창마다 따로 달면 한 창만 다르게 닫힌다.
 */

// 숨겨 둔 창과 사라지는 중인 창은 위에 떠 있는 것으로 세지 않는다.
const OPEN_WINDOWS = '.modal:not(.modal--hidden):not(.modal--closing), .confirm-dialog:not(.confirm-dialog--closing)';

/** `backdrop` 자신을 누르고 떼면 `close` 를 부른다. 안에서 누른 끌기를 배경에서 뗀 것도 배경 click 으로 오지만 닫기가 아니다. */
export function closeOnBackdrop(backdrop, close) {
    let pressed = false;
    backdrop.addEventListener('mousedown', e => {
        // 두 번 누르기의 둘째 누름(detail 2)은 첫 누름이 연 이 창의 배경에 떨어진 것이다 — 닫으라는 손짓이 아니다.
        pressed = e.target === backdrop && !(e.detail > 1);
    });
    backdrop.addEventListener('click', e => {
        if (e.target === backdrop && pressed) close();
    });
}

/**
 * 맨 위에 떠 있을 때의 Esc 로 `close` 를 부른다. 창을 닫는 쪽이 돌려받은 함수를 불러 손잡이를 떼야 한다.
 * `defaultPrevented` 만으로는 모자란다: 위 창이 같은 document 에 나중에 달았으면 아래 창의 손잡이가 먼저 돈다.
 */
export function closeOnEscape(modal, close) {
    const onKey = e => {
        if (e.key !== 'Escape' || e.defaultPrevented) return;
        const open = document.querySelectorAll(OPEN_WINDOWS);
        if (open[open.length - 1] !== modal) return;
        e.preventDefault();
        close();
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
}
