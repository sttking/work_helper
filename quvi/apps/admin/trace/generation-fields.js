/**
 * Generation 한 건을 읽히는 모양으로 그린다 — 입력은 필드별로(system prompt · tools · messages · response format),
 * 출력은 끝난 까닭 · tool 호출 · 응답으로.
 * 서버가 필드와 "직전 호출 대비 달라진 것"(delta)을 준다. 반복되는 부분(system prompt · tool 정의)은 접어 두고, 호출마다
 * 바뀌는 messages 는 펼친다. 전체 prompt 글은 따로 본다(trace-viewers.js 의 prompt viewer).
 *
 * web_quvi js/trace/generation-fields.js 의 사본. 다른 것은 출력 보기를 기억하는 자리 하나다(outputView).
 */

import { colorizeCode } from '../shared/code-field.js';

const esc = (t) => DOMUtils.escapeHtml(t);
const tr = (key, ...args) => I18n.t(key, ...args);

const nbsp = '&nbsp;';

// 함정: renderViewers(trace-viewers.js) 는 이 필드들을 그린 뒤 data-rendered 없는 .hd-prompt-viewer 를 data-text 로 다시
// 그린다 — 표시를 빼면 여기서 채운 본문이 빈 글('-')로 덮인다.
const VIEWER_OPEN = '<div class="hd-prompt-viewer hd-pf__viewer" data-rendered="true">';

function lines(text) {
    return String(text ?? '').split('\n')
        .map(l => `<div class="hd-pv-line">${l ? esc(l) : nbsp}</div>`).join('');
}

function pill(text, tone) {
    return `<span class="pill pill--${tone}">${esc(text)}</span>`;
}

function prettyJson(value) {
    try {
        return JSON.stringify(value, null, 2);
    } catch (e) {
        return String(value);
    }
}

// 저장된 모양(role · toolCalls · toolCallId)을 사람이 아는 표지로 되돌린다.
function roleTag(m) {
    if (m.role === 'user') return '[USER]';
    if (m.role === 'tool') return '[TOOL_RESULT]' + (m.toolCallId ? ` (id: ${m.toolCallId})` : '');
    if (m.role === 'assistant') return (m.toolCalls && m.toolCalls.length) ? '[ASSISTANT_TOOL_CALLS]' : '[ASSISTANT]';
    return `[${String(m.role || 'unknown').toUpperCase()}]`;
}

function messageBlock(m, index, isNew) {
    const body = [];
    if (m.content != null && m.content !== '') body.push(lines(m.content));
    (m.toolCalls || []).forEach(c => {
        body.push(`<div class="hd-pv-line">  tool: ${esc(c.name)}, arguments: ${esc(JSON.stringify(c.arguments ?? {}))}</div>`);
    });
    const badge = isNew ? ` · ${esc(tr('trace.detail.fields.msgs.newBadge'))}` : '';
    return `<div class="hd-pf-msg${isNew ? ' hd-pf-msg--new' : ''}"${isNew ? '' : ' data-old hidden'}>`
        + `<span class="hd-pf-msg__idx">#${index}${badge}</span>`
        + `<span class="hd-pv-role-tag">${esc(roleTag(m))}</span>${body.join('')}</div>`;
}

function section(title, metaHtml, bodyHtml, open, attrs = '') {
    return `<details class="hd-pf"${open ? ' open' : ''} ${attrs}><summary>${esc(title)}`
        + `<span class="hd-pf__meta">${metaHtml}</span></summary>`
        + `<div class="hd-pf__body">${bodyHtml}</div></details>`;
}

function systemPromptSection(f) {
    if (!f.systemPrompt) return '';
    const meta = pill(tr('trace.detail.fields.chars', f.systemPrompt.length), 'neutral')
        + (f.delta && f.delta.systemPromptSame ? pill(tr('trace.detail.fields.sameAsPrevious'), 'green') : '');
    return section(tr('trace.detail.fields.systemPrompt'), meta,
        `${VIEWER_OPEN}${lines(f.systemPrompt)}</div>`, false);
}

function toolsSection(f) {
    const tools = f.tools || [];
    if (!tools.length) return '';
    const added = (f.delta && f.delta.toolsAdded) || [];
    const removed = (f.delta && f.delta.toolsRemoved) || [];
    let meta = pill(tr('trace.detail.fields.count', tools.length), 'neutral');
    if (added.length && added.length < tools.length) {
        meta += pill(tr('trace.detail.fields.toolsAdded', added.join(', ')), 'amber');
    }
    if (removed.length) meta += pill(tr('trace.detail.fields.toolsRemoved', removed.join(', ')), 'amber');
    const chips = tools.map(t => pill((added.includes(t.name) && added.length < tools.length ? '+ ' : '') + t.name,
        added.includes(t.name) && added.length < tools.length ? 'amber' : 'neutral')).join('');
    const defs = tools.map(t => {
        const text = t.raw != null ? t.raw
            : [t.description ? `description: ${t.description}` : '',
               t.parameters ? `parameters: ${prettyJson(t.parameters)}` : ''].filter(Boolean).join('\n');
        return `<details class="hd-pf hd-pf--nested"><summary>${esc(t.name)}</summary>`
            + `<div class="hd-pf__body">${VIEWER_OPEN}${lines(text)}</div></div></details>`;
    }).join('');
    const choice = f.toolChoice ? `<div class="hd-pf__note">tool choice: ${esc(f.toolChoice)}</div>` : '';
    return section(tr('trace.detail.fields.tools'), meta, `<div class="hd-pf__tools">${chips}</div>${choice}${defs}`, false);
}

function messagesSection(f) {
    const messages = f.messages || [];
    const reused = Math.min((f.delta && f.delta.reusedMessages) || 0, messages.length);
    const meta = pill(tr('trace.detail.fields.count', messages.length), 'neutral')
        + (reused > 0
            ? `<span class="segmented segmented--sm" data-pf-msgs-switch>`
              + `<button type="button" class="segmented__option segmented__option--active" data-pf-msgs="new">${esc(tr('trace.detail.fields.msgs.new'))}</button>`
              + `<button type="button" class="segmented__option" data-pf-msgs="all">${esc(tr('trace.detail.fields.msgs.all'))}</button></span>`
            : '');
    const fold = reused > 0
        ? `<div class="hd-pf-fold" data-pf-fold>${esc(tr('trace.detail.fields.msgs.fold', reused))} `
          + `<button type="button" data-pf-msgs="all">${esc(tr('trace.detail.fields.msgs.unfold'))}</button></div>`
        : '';
    const blocks = messages.map((m, i) => messageBlock(m, i, i >= reused)).join('');
    return section(tr('trace.detail.fields.messages'), meta, fold + blocks, true, 'data-pf-messages');
}

function responseFormatSection(f) {
    const rf = f.responseFormat;
    if (!rf) return '';
    const text = rf.raw != null ? rf.raw : prettyJson(rf.schema);
    const meta = rf.name ? pill(rf.name, 'neutral') : '';
    return section(tr('trace.detail.fields.responseFormat'), meta,
        `${VIEWER_OPEN}${lines(text)}</div>`, false);
}

function setMessagesMode(box, mode) {
    box.querySelectorAll('[data-pf-msgs-switch] [data-pf-msgs]').forEach(b => {
        b.classList.toggle('segmented__option--active', b.dataset.pfMsgs === mode);
    });
    box.querySelectorAll('[data-old]').forEach(m => { m.hidden = mode !== 'all'; });
    const fold = box.querySelector('[data-pf-fold]');
    if (fold) fold.hidden = mode === 'all';
}

/** @param fields 서버의 fields JSON(파싱한 것) @param format 'structured' | 'legacy' */
export function renderGenerationFields(el, fields, format) {
    const html = [systemPromptSection(fields), toolsSection(fields), messagesSection(fields),
        responseFormatSection(fields)].join('');
    el.innerHTML = html || `<div class="hd-empty">${esc(tr('trace.detail.fields.empty'))}</div>`;

    const note = el.closest('[data-dt-call]')?.querySelector('[data-pf-note]');
    if (note) {
        note.innerHTML = pill(tr('trace.detail.fields.format.' + (format === 'legacy' ? 'legacy' : 'structured')),
            format === 'legacy' ? 'amber' : 'neutral');
    }
    // 새 메시지만이 기본이다 — 직전 호출과 같은 앞부분이 없으면 전환 자체가 없다.
    const box = el.querySelector('[data-pf-messages]');
    if (box) {
        setMessagesMode(box, box.querySelector('[data-pf-fold]') ? 'new' : 'all');
        // summary 안의 button — 눌러도 접히거나 펴지지 않게 한다.
        box.addEventListener('click', (e) => {
            const b = e.target.closest('[data-pf-msgs]');
            if (!b) return;
            e.preventDefault();
            setMessagesMode(box, b.dataset.pfMsgs);
        });
    }
}

// 출력 판의 보기 — 고른 쪽은 다음 판에서도 그대로다. sandbox 된 frame 은 localStorage 를 열지 못한다(origin 이 없다) — 그때는 이
// 문서가 열려 있는 동안만 기억한다.
const OUTPUT_VIEW_KEY = 'quvi.trace.outputView';
let chosenView = null;

function outputView() {
    try {
        return localStorage.getItem(OUTPUT_VIEW_KEY) === 'json' ? 'json' : 'read';
    } catch (e) {
        return chosenView === 'json' ? 'json' : 'read';
    }
}

function applyOutputView(box, view) {
    box.querySelectorAll('[data-po-view]')
        .forEach(b => b.classList.toggle('segmented__option--active', b.dataset.poView === view));
    box.querySelector('[data-po-read]').hidden = view !== 'read';
    box.nextElementSibling.hidden = view !== 'json';
}

function badge(text, tone) {
    return `<span class="status-badge status-badge--${tone}">${esc(text)}</span>`;
}

// 끝난 까닭 한 줄 — tool 을 부른 것은 성패가 아니라 종류라 pill, 응답을 마쳤는지 끊겼는지는 판정이라 status-badge 다.
function verdictHtml(o, toolCalls) {
    const r = String(o.finishReason);
    if (r === 'TOOL_CALLS' || (toolCalls.length && r !== 'LENGTH')) {
        return pill(tr('trace.detail.output.verdict.toolCalls', toolCalls.length), 'amber')
            + `<span class="hd-po__verdict-text">${esc(toolCalls.map(t => t.name).join(', '))}</span>`;
    }
    if (r === 'STOP') {
        // 말 없이 멈춘 응답은 답을 내지 못한 것이라 '응답 완료'(성공)로 세우지 않는다 — 오류를 따로 적기 전의 기록에서는
        // 버려진 시도와 turn 을 끝낸 시도가 이렇게 보인다.
        const empty = o.content == null || String(o.content).trim() === '';
        return empty ? badge(tr('trace.detail.output.verdict.empty'), 'warning')
            : badge(tr('trace.detail.output.verdict.stop'), 'success');
    }
    if (r === 'LENGTH') return badge(tr('trace.detail.output.verdict.length'), 'error');
    if (r === 'CONTENT_FILTER') return badge(tr('trace.detail.output.verdict.contentFilter'), 'error');
    return badge(r, 'neutral');
}

function parseMaybeJson(v) {
    if (typeof v !== 'string') return v;
    const t = v.trim();
    if (!t.startsWith('{') && !t.startsWith('[')) return v;
    try {
        return JSON.parse(t);
    } catch (e) {
        return v;
    }
}

const isPlainObject = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);

// 값 한 칸 — sql 은 SQL 칸, 짧은 이름 목록은 칩, 같은 모양 객체의 배열은 표, 나머지 객체는 JSON 글.
function valueHtml(key, v) {
    if (typeof v === 'string' && /sql$/i.test(key)) return `<pre class="hd-sql-block">${esc(v)}</pre>`;
    if (Array.isArray(v) && v.length && v.every(x => typeof x === 'string' && x.length <= 60)) {
        return `<span class="hd-po__chips">${v.map(x => pill(x, 'neutral')).join('')}</span>`;
    }
    if (Array.isArray(v) && v.length && v.every(isPlainObject)) {
        const cols = [...new Set(v.flatMap(Object.keys))];
        const cell = (x) => (x == null ? '' : esc(typeof x === 'object' ? JSON.stringify(x) : String(x)));
        return `<table class="hd-po__table"><thead><tr>${cols.map(c => `<th>${esc(c)}</th>`).join('')}</tr></thead>`
            + `<tbody>${v.map(r => `<tr>${cols.map(c => `<td>${cell(r[c])}</td>`).join('')}</tr>`).join('')}</tbody></table>`;
    }
    if (v !== null && typeof v === 'object') return `<pre class="hd-po__json">${esc(prettyJson(v))}</pre>`;
    if (typeof v === 'string') return `<span class="hd-po__text">${esc(v)}</span>`;
    return `<code>${esc(String(v))}</code>`;
}

function kvHtml(obj) {
    return `<dl class="hd-po__kv">${Object.entries(obj)
        .map(([k, v]) => `<dt>${esc(k)}</dt><dd>${valueHtml(k, v)}</dd>`).join('')}</dl>`;
}

function toolCallHtml(t) {
    const args = parseMaybeJson(t.arguments);
    const body = isPlainObject(args)
        ? (Object.keys(args).length ? kvHtml(args) : `<div class="hd-po__none">${esc(tr('trace.detail.output.noArguments'))}</div>`)
        : `<div class="hd-po__plain">${valueHtml('', args)}</div>`;
    return `<div class="hd-po__card"><div class="hd-po__card-head">${pill('tool', 'purple')}`
        + `<span class="hd-po__card-name">${esc(t.name)}</span></div>${body}</div>`;
}

function contentHtml(content) {
    const parsed = parseMaybeJson(content);
    if (isPlainObject(parsed)) return `<div class="hd-po__card">${kvHtml(parsed)}</div>`;
    if (parsed !== content) return `<div class="hd-po__card"><div class="hd-po__plain">${valueHtml('', parsed)}</div></div>`;
    return `<div class="hd-po__card"><div class="hd-po__plain hd-po__text">${esc(content)}</div></div>`;
}

// 응답을 받은 뒤 처리에서 실패한 호출 — 응답의 끝난 까닭(대개 '응답 완료')이 아니라 그 오류가 이 호출의 판정이다.
function failureHtml(failure) {
    return `<div class="hd-pf__toolbar"><span class="hd-po__verdict">`
        + `${badge(tr('trace.detail.output.verdict.failed'), 'error')}</span></div>`
        + `<div class="hd-attempt__error">${esc(failure)}</div>`;
}

/**
 * 출력(JSON)이 응답 모양({finishReason, thinking?, content?, toolCalls?})이면 읽히는 모양을 JSON 나무 앞에 세우고
 * 나무는 「JSON」 쪽으로 접는다. 응답 모양이 아니면 나무만 둔다. failure 가 있으면 끝난 까닭 대신 그 오류를 세운다.
 */
export function renderOutput(viewerEl, rawOutput, failure) {
    if (viewerEl.dataset.pfHeader) return;
    let o;
    try {
        o = JSON.parse(rawOutput);
    } catch (e) {
        o = null;
    }
    if (!isPlainObject(o) || o.finishReason == null) {
        if (failure) {
            viewerEl.dataset.pfHeader = 'true';
            viewerEl.insertAdjacentHTML('beforebegin', `<div>${failureHtml(failure)}</div>`);
        }
        return;
    }
    viewerEl.dataset.pfHeader = 'true';

    const toolCalls = Array.isArray(o.toolCalls) ? o.toolCalls : [];
    const parts = [];
    if (o.thinking) {
        parts.push(`<details class="hd-po__thinking"><summary>${esc(tr('trace.detail.fields.output.thinking'))}`
            + ` · ${esc(tr('trace.detail.fields.chars', o.thinking.length))}</summary>`
            + `<div class="hd-po__text">${esc(o.thinking)}</div></details>`);
    }
    toolCalls.forEach(t => parts.push(toolCallHtml(t)));
    if (o.content != null && o.content !== '') parts.push(contentHtml(o.content));

    const verdict = failure ? badge(tr('trace.detail.output.verdict.failed'), 'error') : verdictHtml(o, toolCalls);
    viewerEl.insertAdjacentHTML('beforebegin', `<div data-po>`
        + `<div class="hd-pf__toolbar"><span class="hd-po__verdict" title="finishReason: ${esc(String(o.finishReason))}">`
        + `${verdict}</span>`
        + `<div class="segmented segmented--sm hd-po__switch">`
        + `<button type="button" class="segmented__option" data-po-view="read">${esc(tr('trace.detail.output.view.read'))}</button>`
        + `<button type="button" class="segmented__option" data-po-view="json">JSON</button></div></div>`
        + (failure ? `<div class="hd-attempt__error">${esc(failure)}</div>` : '')
        + `<div data-po-read>${parts.join('')}</div></div>`);
    const box = viewerEl.previousElementSibling;
    // 칠한 표시를 단다 — 탭을 갔다 오면 UtteranceTrace 의 SQL 칠하기가 이 칸을 또 훑는데, 칠한 칸의 textContent 에는 줄바꿈이 없다.
    box.querySelectorAll('.hd-sql-block').forEach(el => {
        el.setAttribute('data-colorized', 'true');
        colorizeCode(el, el.textContent, 'sql');
    });
    applyOutputView(box, outputView());
    box.addEventListener('click', (e) => {
        const b = e.target.closest('[data-po-view]');
        if (!b) return;
        chosenView = b.dataset.poView;
        try {
            localStorage.setItem(OUTPUT_VIEW_KEY, b.dataset.poView);
        } catch (err) { /* 기억하지 못해도 이 판은 바뀐다 */ }
        document.querySelectorAll('[data-po]').forEach(x => applyOutputView(x, b.dataset.poView));
    });
}

/** 전체 prompt 글에서 구역 표지(========== NAME ==========)로 건너뛰는 칩을 만든다. */
export function buildPromptJump(pane) {
    const jump = pane.querySelector('[data-pf-jump]');
    if (!jump || jump.dataset.built) return;
    jump.dataset.built = 'true';
    pane.querySelectorAll('.hd-pv-section-tag').forEach(tag => {
        const name = tag.textContent.replace(/=/g, '').trim();
        const chip = document.createElement('button');
        chip.type = 'button';
        chip.className = 'pill pill--blue pill--uppercase';
        chip.textContent = name;
        chip.addEventListener('click', () => tag.scrollIntoView({ block: 'nearest' }));
        jump.appendChild(chip);
    });
}
