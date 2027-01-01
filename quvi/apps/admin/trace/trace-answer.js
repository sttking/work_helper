/**
 * 발화 상세의 답 칸 — 사용자가 받은 답을 채팅처럼 markdown 으로 그린다. 서버는 원문을 글자로 내려 주고, 그린 판 곁의
 * [원문] 으로 그 글자를 다시 본다. 그린 모양이 원문과 같은 답(글뿐인 답)에는 [원문] 을 세우지 않는다.
 *
 * web_quvi js/trace/trace-answer.js 의 사본. 다른 것 하나: web_quvi 는 이 화면만 싣는 marked 에 설정을 걸었고, 앱의 marked 는
 * Semantic Context 본문도 그려 이 설정(줄바꿈 유지·취소선 끔)을 거기에 번지지 않게 제 instance 에 건다.
 */

// 채팅이 그린 답과 같은 모양이어야 같은 답으로 읽힌다 — chat part 와 같은 marked 설정(줄바꿈 유지, ~ 취소선 끔)이다.
// 공용 안전 설정을 못 걸면 null — 답은 글자로 남는다.
let answerMarked = null;
function configureMarked() {
    if (answerMarked) return answerMarked;
    if (!window.marked || typeof window.marked.Marked !== 'function' || !window.QuviMarkdown) return null;
    const instance = new window.marked.Marked();
    if (!window.QuviMarkdown.secure(instance)) return null;
    instance.use({ breaks: true, gfm: true, tokenizer: { del() { return undefined; } } });
    answerMarked = instance;
    return answerMarked;
}

function render(text) {
    const marked = configureMarked();
    if (!marked) return null;
    try {
        return marked.parse(text);
    } catch (e) {
        return null;
    }
}

function mount(source) {
    const html = render(source.textContent || '');
    if (html == null) return;
    const drawn = document.createElement('div');
    drawn.className = 'hd-answer__body hd-answer__md';
    drawn.innerHTML = html;
    if ([...drawn.querySelectorAll('*')].every(n => n.tagName === 'P' || n.tagName === 'BR')) return;

    const toggle = document.createElement('button');
    toggle.type = 'button';
    toggle.className = 'button button--ghost button--xs hd-answer__source-toggle';
    toggle.textContent = I18n.t('trace.detail.answer.source');
    toggle.setAttribute('aria-pressed', 'false');
    toggle.addEventListener('click', () => {
        const showSource = toggle.getAttribute('aria-pressed') !== 'true';
        toggle.setAttribute('aria-pressed', String(showSource));
        source.hidden = !showSource;
        drawn.hidden = showSource;
    });

    source.hidden = true;
    source.after(drawn);
    drawn.after(toggle);
}

export const TraceAnswer = {
    init(root) {
        root.querySelectorAll('[data-trace-answer]').forEach(mount);
    },
};
