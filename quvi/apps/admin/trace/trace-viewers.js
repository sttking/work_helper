/**
 * 발화 상세 판의 본문 칸 — node 상태·turn 기록·prompt·출력을 그 칸이 처음 보일 때 받아 그린다. web_quvi js/trace/UtteranceTrace.js
 * 의 사본(renderViewers 와 prompt 그리기). 다른 것은 받는 길 하나다: web_quvi 는 칸의 `data-lazy-url` 을 fetch 했고, 앱은 칸의
 * `data-lazy`(lazyKey 가 지은 열쇠)로 도구(GetWorkflowTrace 의 state·record·llmCall view)를 부른다. 받은 모양은 web_quvi 의
 * 조각 컨트롤러가 내던 것과 같게 맞춘다 — node 상태·기록은 `{ data }`, Generation 은 `{ format, prompt, fields, output, failure }`.
 */
import { TraceAPI } from '../core/trace-api.js';
import { colorizeCode } from '../shared/code-field.js';
import { renderGenerationFields, renderOutput } from './generation-fields.js';
import { renderJsonTree } from './json-tree.js';

const escapeHtml = (t) => DOMUtils.escapeHtml(t);

/**
 * 칸이 받을 것의 열쇠. `kind` 는 node-state(id = nodeId)·record(id = 기록 칸 이름)·generation(id = generationId) 이고, fields 는
 * Generation 의 필드별 보기와 출력(view=fields)이다. 같은 열쇠의 칸들은 한 번 받은 것을 나눠 쓴다.
 */
export function lazyKey(kind, workflowId, id, fields) {
    return kind + '/' + encodeURIComponent(workflowId) + '/' + encodeURIComponent(id) + (fields ? '?view=fields' : '');
}

function call(key) {
    const m = /^(node-state|record|generation)\/([^/]*)\/([^/?]*)(\?view=fields)?$/.exec(key || '');
    if (!m) return Promise.reject(new Error('unknown lazy key ' + key));
    const workflowId = decodeURIComponent(m[2]);
    const id = decodeURIComponent(m[3]);
    if (m[1] === 'node-state') return TraceAPI.nodeState(workflowId, id).then(data => ({ data }));
    if (m[1] === 'record') return TraceAPI.record(workflowId, id).then(data => ({ data }));
    return TraceAPI.generation(workflowId, id, !!m[4]);
}

// ─── 문법 강조 ─────────────────────────────────────────
// 칠하는 칸에 코드 테마(sql-theme.css)를 건다 — web_quvi 의 Monaco colorize 가 칸에 제 테마를 입히던 자리다.
export function colorizeSqlBlocks(root) {
    root.querySelectorAll('.hd-sql-block:not([data-colorized])').forEach(el => {
        el.setAttribute('data-colorized', 'true');
        colorizeCode(el, el.textContent, 'sql');
    });
}

// fence 에 흔히 쓰는 줄임말 → 언어 id. 앱은 SQL 만 칠하고 나머지는 글자 그대로 둔다(shared/code-field.js).
const FENCE_LANGS = { js: 'javascript', ts: 'typescript', py: 'python', yml: 'yaml', md: 'markdown', sh: 'shell', bash: 'shell' };

function _colorizeFences(root) {
    root.querySelectorAll('.hd-pv-code-block code[data-lang]').forEach(code => {
        const lang = code.dataset.lang.split(/\s+/)[0].toLowerCase();
        colorizeCode(code, code.textContent, FENCE_LANGS[lang] || lang);
    });
}

// ─── Prompt/Output Renderer ──────────────────────────────────
function _renderPromptHtml(text) {
    if (!text || text === '-') return '<span class="hd-pv-empty">-</span>';

    const lines = text.split('\n');
    const result = [];
    let inCodeBlock = false;
    let codeBlockLang = '';
    let codeLines = [];

    for (let i = 0; i < lines.length; i++) {
        const line = lines[i];

        if (line.trimStart().startsWith('```')) {
            if (!inCodeBlock) {
                inCodeBlock = true;
                codeBlockLang = line.trimStart().slice(3).trim();
                codeLines = [];
                continue;
            } else {
                inCodeBlock = false;
                const codeText = codeLines.join('\n');
                const langLabel = codeBlockLang ? `<span class="hd-pv-code-lang">${escapeHtml(codeBlockLang)}</span>` : '';
                // fence 언어 이름은 사용자 글이다 — escapeHtml 은 따옴표를 바꾸지 않으니 언어 id 로 쓸 글자만 남겨 속성에 넣는다.
                const langId = (codeBlockLang.match(/^[\w+#.-]+/) || [''])[0];
                const langAttr = langId ? ` data-lang="${langId}"` : '';
                result.push(`<div class="hd-pv-code-block">${langLabel}<pre><code${langAttr}>${escapeHtml(codeText)}</code></pre></div>`);
                codeBlockLang = '';
                continue;
            }
        }

        if (inCodeBlock) {
            codeLines.push(line);
            continue;
        }

        result.push(_highlightLine(escapeHtml(line)));
    }

    if (inCodeBlock && codeLines.length > 0) {
        const codeText = codeLines.join('\n');
        result.push(`<div class="hd-pv-code-block"><pre><code>${escapeHtml(codeText)}</code></pre></div>`);
    }

    return result.join('\n');
}

function _highlightLine(escapedLine) {
    let line = escapedLine;

    // Section separator tags (========== TAG_NAME ==========)
    if (/^={5,}\s+\w+/.test(line)) {
        return `<div class="hd-pv-line"><span class="hd-pv-section-tag">${line}</span></div>`;
    }

    // Message role tags ([USER], [ASSISTANT], etc.)
    if (/^\[(USER|ASSISTANT|TOOL_RESULT|ASSISTANT_TOOL_CALLS)\]/.test(line)) {
        return `<div class="hd-pv-line"><span class="hd-pv-role-tag">${line}</span></div>`;
    }

    // XML/HTML tags
    line = line.replace(/(&lt;\/?[\w:.-]+(?:\s[^&]*?)?\/?\s*&gt;)/g, '<span class="hd-pv-xml-tag">$1</span>');

    // Markdown headers
    if (/^#{1,6}\s/.test(line)) {
        line = `<span class="hd-pv-md-header">${line}</span>`;
    }

    // {{variables}} or {variable}
    line = line.replace(/(\{\{[\w.]+\}\}|\{[\w.]+\})/g, '<span class="hd-pv-variable">$1</span>');

    return `<div class="hd-pv-line">${line || '&nbsp;'}</div>`;
}

// ─── Lazy cache (열쇠 -> Promise<받은 것>) ───────────────
// 같은 열쇠를 두 칸이 동시에 펼칠 때 부르기 1회로 공유한다. 새 발화를 열 때 clearLazy 로 비운다.
const _lazyCache = new Map();

export function clearLazy() {
    _lazyCache.clear();
}

/** 칸의 열쇠로 받는다 — 거절은 그 사유(quvi-data 가 범위 밖·지운 발화로 거절한 말)를 단 Error 로 reject 한다. */
export function fetchLazy(key) {
    if (_lazyCache.has(key)) return _lazyCache.get(key);
    const promise = call(key);
    _lazyCache.set(key, promise);
    promise.catch(() => _lazyCache.delete(key));
    return promise;
}

// ─── Render viewer elements inside a container ───────────────
// viewer 가 data-lazy 를 가지고 있으면 받은 뒤 data-lazy-field 값을 그린다. 없으면 inline data-json/data-text 를 그린다.
export async function renderViewers(container) {
    if (!container) return;
    colorizeSqlBlocks(container);

    const renderJson = (el, json) => {
        let value;
        try {
            value = JSON.parse(json);
        } catch {
            el.textContent = json;
            return;
        }
        renderJsonTree(el, value);
    };

    const resolveLazy = async (el) => {
        const field = el.dataset.lazyField || 'data';
        Loading.into(el, { center: true });
        const data = await fetchLazy(el.dataset.lazy);
        return data[field] ?? '';
    };

    const jsonViewers = Array.from(container.querySelectorAll('.hd-json-viewer:not([data-rendered])'));
    // 필드별 보기 — 같은 열쇠(view=fields)의 응답을 출력 viewer 와 나눠 쓴다.
    const fieldViews = Array.from(container.querySelectorAll('[data-pf-load]:not([data-rendered])'));
    const promptViewers = Array.from(container.querySelectorAll('.hd-prompt-viewer:not([data-rendered])'));

    const renderJsonViewer = async (el) => {
        el.setAttribute('data-rendered', 'true');
        try {
            const json = el.dataset.lazy ? await resolveLazy(el) : (el.dataset.json || '');
            renderJson(el, json);
            if (el.hasAttribute('data-pf-output')) {
                const failure = el.dataset.lazy ? (await fetchLazy(el.dataset.lazy)).failure : null;
                renderOutput(el, json, failure);
            }
        } catch (e) {
            el.innerHTML = Loading.failHtml(e.message);
            el.removeAttribute('data-rendered');
        }
    };

    const renderFieldView = async (el) => {
        el.setAttribute('data-rendered', 'true');
        Loading.into(el, { center: true });
        try {
            const data = await fetchLazy(el.dataset.lazy);
            renderGenerationFields(el, JSON.parse(data.fields || '{}'), data.format);
        } catch (e) {
            el.innerHTML = `<pre class="hd-pf__failed">${escapeHtml(I18n.t('trace.detail.lazyFailed', e.message))}</pre>`;
            el.removeAttribute('data-rendered');
        }
    };

    const renderPromptViewer = async (el) => {
        el.setAttribute('data-rendered', 'true');
        try {
            const text = el.dataset.lazy ? await resolveLazy(el) : (el.dataset.text || '');
            el.innerHTML = _renderPromptHtml(text);
            _colorizeFences(el);
        } catch (e) {
            el.innerHTML = Loading.failHtml(e.message);
            el.removeAttribute('data-rendered');
        }
    };

    // 함께 받는다 — 하나씩 기다리면 한 판에 함께 선 시도들 중 숨은 앞 시도의 본문을 다 받기까지 보이는 시도가 빈 채로 선다.
    await Promise.all([
        ...jsonViewers.map(renderJsonViewer),
        ...fieldViews.map(renderFieldView),
        ...promptViewers.map(renderPromptViewer),
    ]);
}
