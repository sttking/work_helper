/**
 * `pre[data-copyable]` 상자마다 [언어 · 복사] 머리줄을 상자 바로 앞에 끼운다. 속성값이 언어 이름이다(비면 `data-code-lang`).
 * web_quvi common/code-copy.js 와 dom-utils.js 의 copyToClipboard 사본.
 *
 * 다른 것 둘: web_quvi 는 문서에 새로 붙는 상자를 MutationObserver 로 지켜봤고, 앱은 상자를 그린 화면이 그린 뒤 frameCodeBoxes 를
 * 부른다(이 상자를 그리는 화면이 Trace 발화 상세 하나다). 그리고 frame 은 sandbox 라 clipboard API 가 막힐 수 있어, 거절되면
 * execCommand 로 한 번 더 해 본다 — 그것도 안 되면 reject 하고 부른 쪽이 실패를 알린다(복사됨을 보이면 안 된다).
 *
 * 머리줄을 상자 안이 아니라 앞에 두는 이유: 문법 강조(colorizeCode)가 상자의 innerHTML 을 통째로 갈아 끼우고, 그리는 쪽이 상자의
 * textContent 를 다시 읽는다.
 */
import './icons.js';

const SELECTOR = 'pre[data-copyable]';

function execCopy(text) {
    const textarea = document.createElement('textarea');
    textarea.value = text;
    // 화면 밖이 아니라 화면 안에 투명하게 둔다 — 스크롤 밖으로 보내면 select() 가 먹지 않는 브라우저가 있다.
    textarea.style.position = 'fixed';
    textarea.style.top = '0';
    textarea.style.opacity = '0';
    document.body.appendChild(textarea);
    textarea.select();
    let ok = false;
    try { ok = document.execCommand('copy'); } catch (e) { ok = false; } finally { document.body.removeChild(textarea); }
    return ok ? Promise.resolve() : Promise.reject(new Error('execCommand copy failed'));
}

/** 글을 클립보드에 쓴다. 쓰지 못하면 reject 한다 — 부르는 쪽이 "복사됨" 을 보이면 안 되므로 조용히 삼키지 않는다. */
export function copyToClipboard(text) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
        return navigator.clipboard.writeText(text).catch(() => execCopy(text));
    }
    return execCopy(text);
}

function frame(pre) {
    const prev = pre.previousElementSibling;
    if (prev && prev._codeCopyFor === pre) return;
    const bar = document.createElement('div');
    bar.className = 'code-copy-bar';
    bar._codeCopyFor = pre;
    const lang = document.createElement('span');
    lang.className = 'code-copy-bar__lang';
    lang.textContent = pre.getAttribute('data-copyable') || pre.getAttribute('data-code-lang') || '';
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'code-copy-bar__btn';
    btn.title = I18n.t('common.copy');
    btn.setAttribute('aria-label', btn.title);
    btn.innerHTML = window.ICONS.copy;
    bar.appendChild(lang);
    bar.appendChild(btn);
    pre.parentNode.insertBefore(bar, pre);
}

// innerText 다 — 문법 강조가 줄을 <br> 로 나누면 textContent 로는 줄바꿈이 사라진다.
function textOf(pre) {
    return (pre.innerText || pre.textContent || '').replace(/\n$/, '');
}

function onClick(e) {
    const btn = e.target.closest && e.target.closest('.code-copy-bar__btn');
    if (!btn) return;
    e.stopPropagation(); // 상자가 펼침 행·카드 머리 안에 있어도 그쪽 click 으로 번지지 않게
    const pre = btn.parentNode._codeCopyFor;
    if (!pre) return;
    copyToClipboard(textOf(pre)).then(() => {
        btn.innerHTML = window.ICONS.check;
        btn.classList.add('code-copy-bar__btn--done');
        setTimeout(() => {
            btn.innerHTML = window.ICONS.copy;
            btn.classList.remove('code-copy-bar__btn--done');
        }, 1500);
    }, () => {
        SemanticUtils.showAlert(I18n.t('common.copyFailed'), 'error');
    });
}

/** root 안의 상자(와 root 자신)에 머리줄을 끼우고, 그 root 에서 [복사] 를 받는다. 같은 root 에 다시 불러도 손잡이는 하나다. */
export function frameCodeBoxes(root) {
    if (root.matches && root.matches(SELECTOR)) frame(root);
    root.querySelectorAll(SELECTOR).forEach(frame);
    if (!root._codeCopyWired) {
        root._codeCopyWired = true;
        root.addEventListener('click', onClick);
    }
}
