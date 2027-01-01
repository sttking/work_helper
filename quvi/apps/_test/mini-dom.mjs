// web_quvi src/test/js/mini-dom.mjs 의 사본. 테스트용 작은 DOM — 브라우저 없이 화면 모듈 여럿을 한 문서 위에 함께 올린다. innerHTML 은 진짜로 파싱되어 나무가 되고,
// querySelector·closest 는 그 나무를 고른다. CSS 는 고른 파일의 규칙 중 display 를 정하는 것만 읽어 "보이는가" 를 잰다.
// 파일 이름이 `*.test.mjs` 가 아니라 `node --test` 가 직접 돌리지 않는다.
import fs from 'node:fs';
import vm from 'node:vm';

// 브라우저에선 앱이 화면 스크립트보다 먼저 싣는 window.Loading — 화면 모듈이 맨 이름으로 부르므로 앱의 그 파일을 띄워 전역에 둔다.
// 문구는 부르는 순간의 globalThis.I18n 을 읽는다(테스트가 import 뒤에 I18n 을 둔다).
const LOADING_SOURCES = ['escape.js', 'loading.js']
    .map(f => fs.readFileSync(new URL('../admin/shared/' + f, import.meta.url), 'utf8'));

/** 화면 스크립트를 제 vm context 에서 돌리는 테스트용 — 진짜 Loading 을 그 context 에 싣는다. ctx.window 를 먼저 둔다(문구는 그 window.I18n). */
export function installLoading(ctx) {
    for (const src of LOADING_SOURCES) vm.runInContext(src, ctx);
    return ctx.window.Loading;
}

if (!globalThis.Loading) {
    const ctx = vm.createContext({});
    ctx.window = { get I18n() { return globalThis.I18n; } };
    globalThis.Loading = installLoading(ctx);
}

/** 손으로 지은 단추 흉내(dataset·disabled 만 가진 객체)에 Loading.button 이 부르는 classList·setAttribute·removeAttribute 를 단다 — `{ ...busyParts() }`. */
export function busyParts() {
    const classes = new Set();
    return {
        classList: { contains: c => classes.has(c), add: c => { classes.add(c); }, remove: c => { classes.delete(c); } },
        setAttribute() {},
        removeAttribute() {},
    };
}

const VOID = new Set(['area', 'base', 'br', 'col', 'embed', 'hr', 'img', 'input', 'link', 'meta', 'source', 'track', 'wbr']);
const RAW = new Set(['textarea', 'script', 'style', 'pre-raw']);

function decode(s) {
    return s.replace(/&(amp|lt|gt|quot|#39|#x27|nbsp);/g, (m, e) =>
        ({ amp: '&', lt: '<', gt: '>', quot: '"', '#39': "'", '#x27': "'", nbsp: ' ' })[e]);
}
function encodeText(s) { return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;'); }
function encodeAttr(s) { return s.replace(/&/g, '&amp;').replace(/"/g, '&quot;'); }

class Text {
    constructor(data, doc) { this.nodeType = 3; this.data = data; this.parentNode = null; this.ownerDocument = doc; }
    get textContent() { return this.data; }
    set textContent(v) { this.data = String(v); }
}

class Element {
    constructor(tagName, doc) {
        this.nodeType = 1;
        this.tagName = tagName.toUpperCase();
        this.localName = tagName.toLowerCase();
        this.attrs = new Map();
        this.childNodes = [];
        this.parentNode = null;
        this.ownerDocument = doc;
        this._value = undefined;
        const self = this;
        this.classList = {
            contains: (c) => self._classes().includes(c),
            add: (...cs) => { const s = new Set(self._classes()); cs.forEach(c => s.add(c)); self._setClasses(s); },
            remove: (...cs) => { const s = new Set(self._classes()); cs.forEach(c => s.delete(c)); self._setClasses(s); },
            toggle: (c, force) => {
                const on = force === undefined ? !self._classes().includes(c) : !!force;
                if (on) self.classList.add(c); else self.classList.remove(c);
                return on;
            },
        };
        this.dataset = new Proxy({}, {
            get: (_, k) => (typeof k === 'string' ? self.getAttribute('data-' + kebab(k)) ?? undefined : undefined),
            set: (_, k, v) => { self.setAttribute('data-' + kebab(k), String(v)); return true; },
            has: (_, k) => self.hasAttribute('data-' + kebab(k)),
            deleteProperty: (_, k) => { self.removeAttribute('data-' + kebab(k)); return true; },
        });
    }
    _classes() { return (this.getAttribute('class') || '').split(/\s+/).filter(Boolean); }
    _setClasses(s) { this.setAttribute('class', [...s].join(' ')); }
    get children() { return this.childNodes.filter(n => n.nodeType === 1); }
    get nextElementSibling() { const kin = this.parentNode ? this.parentNode.children : []; return kin[kin.indexOf(this) + 1] || null; }
    get previousElementSibling() { const kin = this.parentNode ? this.parentNode.children : []; return kin[kin.indexOf(this) - 1] || null; }
    get firstElementChild() { return this.children[0] || null; }
    get lastElementChild() { return this.children[this.children.length - 1] || null; }
    get parentElement() { return this.parentNode && this.parentNode.nodeType === 1 ? this.parentNode : null; }
    get id() { return this.getAttribute('id') || ''; }
    set id(v) { this.setAttribute('id', v); }
    get className() { return this.getAttribute('class') || ''; }
    set className(v) { this.setAttribute('class', v); }
    get hidden() { return this.hasAttribute('hidden'); }
    set hidden(v) { if (v) this.setAttribute('hidden', ''); else this.removeAttribute('hidden'); }
    get disabled() { return this.hasAttribute('disabled'); }
    set disabled(v) { if (v) this.setAttribute('disabled', ''); else this.removeAttribute('disabled'); }
    get value() {
        if (this._value !== undefined) return this._value;
        if (this.localName === 'textarea') return this.textContent;
        if (this.localName === 'select') {
            // 브라우저처럼 selected 가 붙은 option, 없으면 첫 option 의 값.
            const options = this.querySelectorAll('option');
            const chosen = options.find(o => o.hasAttribute('selected')) || options[0];
            return chosen ? chosen.value : '';
        }
        return this.getAttribute('value') || '';
    }
    set value(v) { this._value = String(v); }
    get checked() { return this._checked !== undefined ? this._checked : this.hasAttribute('checked'); }
    set checked(v) { this._checked = !!v; }
    get files() { return this._files || (this.localName === 'input' && this.getAttribute('type') === 'file' ? [] : undefined); }
    set files(v) { this._files = v; }
    getAttribute(n) { return this.attrs.has(n) ? this.attrs.get(n) : null; }
    setAttribute(n, v) { this.attrs.set(n, String(v)); }
    removeAttribute(n) { this.attrs.delete(n); }
    hasAttribute(n) { return this.attrs.has(n); }
    toggleAttribute(n, force) {
        const on = force === undefined ? !this.attrs.has(n) : !!force;
        if (on) this.attrs.set(n, ''); else this.attrs.delete(n);
        return on;
    }
    get textContent() { return this.childNodes.map(n => n.textContent).join(''); }
    set textContent(v) { this.childNodes = []; this.appendChild(new Text(String(v), this.ownerDocument)); }
    get innerHTML() { return this.childNodes.map(serialize).join(''); }
    set innerHTML(html) {
        this.childNodes.forEach(n => { n.parentNode = null; });
        this.childNodes = [];
        parseInto(this, String(html), this.ownerDocument);
    }
    get outerHTML() { return serialize(this); }
    appendChild(n) {
        if (n.parentNode) n.parentNode.removeChild(n);
        n.parentNode = this;
        this.childNodes.push(n);
        return n;
    }
    append(...nodes) { nodes.forEach(n => this.appendChild(typeof n === 'string' ? new Text(n, this.ownerDocument) : n)); }
    replaceChildren(...nodes) { this.childNodes.slice().forEach(c => this.removeChild(c)); this.append(...nodes); }
    insertBefore(n, ref) {
        if (!ref) return this.appendChild(n);
        if (n.parentNode) n.parentNode.removeChild(n);
        n.parentNode = this;
        this.childNodes.splice(this.childNodes.indexOf(ref), 0, n);
        return n;
    }
    removeChild(n) { this.childNodes = this.childNodes.filter(c => c !== n); n.parentNode = null; return n; }
    remove() { if (this.parentNode) this.parentNode.removeChild(this); }
    cloneNode(deep) {
        const copy = this.ownerDocument.createElement(this.localName);
        this.attrs.forEach((v, k) => copy.setAttribute(k, v));
        if (deep) copy.innerHTML = this.innerHTML;
        return copy;
    }
    after(n) {
        const parent = this.parentNode;
        if (parent) parent.insertBefore(n, parent.childNodes[parent.childNodes.indexOf(this) + 1] || null);
    }
    replaceWith(n) {
        const parent = this.parentNode;
        if (!parent) return;
        if (n.parentNode) n.parentNode.removeChild(n);
        parent.childNodes[parent.childNodes.indexOf(this)] = n;
        n.parentNode = parent;
        this.parentNode = null;
    }
    insertAdjacentHTML(pos, html) {
        const holder = new Element('div', this.ownerDocument);
        parseInto(holder, html, this.ownerDocument);
        const nodes = [...holder.childNodes];
        nodes.forEach(n => { n.parentNode = null; });
        if (pos === 'beforeend') nodes.forEach(n => this.appendChild(n));
        else if (pos === 'afterbegin') {
            nodes.forEach(n => { n.parentNode = this; });
            this.childNodes = nodes.concat(this.childNodes);
        } else if (pos === 'beforebegin' || pos === 'afterend') {
            const parent = this.parentNode;
            const at = parent.childNodes.indexOf(this) + (pos === 'afterend' ? 1 : 0);
            nodes.forEach(n => { n.parentNode = parent; });
            parent.childNodes.splice(at, 0, ...nodes);
        } else throw new Error('insertAdjacentHTML ' + pos + ' 는 이 DOM 에 없다');
    }
    contains(n) { for (let c = n; c; c = c.parentNode) if (c === this) return true; return false; }
    get isConnected() { return this.ownerDocument.documentElement.contains(this); }
    matches(sel) { return matches(this, sel); }
    closest(sel) { for (let c = this; c && c.nodeType === 1; c = c.parentNode) if (matches(c, sel)) return c; return null; }
    querySelectorAll(sel) {
        // `:scope > x` — table-sort 가 머리글의 정렬 button 을 이렇게 찾는다. 직계 자식만 본다.
        const direct = /^:scope\s*>\s*(.+)$/.exec(sel);
        if (direct) return this.children.filter(e => matches(e, direct[1]));
        return descendants(this).filter(e => matches(e, sel, this));
    }
    querySelector(sel) { return this.querySelectorAll(sel)[0] || null; }
    getElementsByTagName(t) { return descendants(this).filter(e => e.localName === t.toLowerCase()); }
    focus() {}
    // 배치가 없다 — 그리지 않은 요소처럼 모두 0 이다. 배치를 재는 테스트는 그 요소에 덮어쓴다.
    getBoundingClientRect() { return { top: 0, bottom: 0, left: 0, right: 0, width: 0, height: 0 }; }
    click() { return this.ownerDocument.dispatch('click', this); }
    dispatchEvent(ev) { this.ownerDocument.dispatch(ev.type, this, { detail: ev.detail }); return true; }
    addEventListener(type, fn) { ((this.listeners ||= {})[type] ||= []).push(fn); }
    removeEventListener(type, fn) { if (this.listeners?.[type]) this.listeners[type] = this.listeners[type].filter(f => f !== fn); }
}

function kebab(k) { return k.replace(/[A-Z]/g, m => '-' + m.toLowerCase()); }

function descendants(root) {
    const out = [];
    const walk = (n) => n.childNodes.forEach(c => { if (c.nodeType === 1) { out.push(c); walk(c); } });
    walk(root);
    return out;
}

function serialize(n) {
    if (n.nodeType === 3) return n.parentNode && RAW.has(n.parentNode.localName) ? encodeText(n.data) : encodeText(n.data);
    const attrs = [...n.attrs].map(([k, v]) => (v === '' ? ` ${k}` : ` ${k}="${encodeAttr(v)}"`)).join('');
    if (VOID.has(n.localName)) return `<${n.localName}${attrs}>`;
    return `<${n.localName}${attrs}>${n.childNodes.map(serialize).join('')}</${n.localName}>`;
}

function parseInto(parent, html, doc) {
    const stack = [parent];
    let i = 0;
    const top = () => stack[stack.length - 1];
    while (i < html.length) {
        if (html.startsWith('<!--', i)) {
            const end = html.indexOf('-->', i);
            i = end < 0 ? html.length : end + 3;
            continue;
        }
        if (html.startsWith('<!', i)) { i = html.indexOf('>', i) + 1; continue; }
        if (html.startsWith('</', i)) {
            const end = html.indexOf('>', i);
            const name = html.slice(i + 2, end).trim().toLowerCase();
            for (let s = stack.length - 1; s > 0; s--) {
                if (stack[s].localName === name) { stack.length = s; break; }
            }
            i = end + 1;
            continue;
        }
        if (html[i] === '<' && /[A-Za-z]/.test(html[i + 1] || '')) {
            const m = /^<([A-Za-z][\w:-]*)/.exec(html.slice(i));
            const el = new Element(m[1], doc);
            i += m[0].length;
            // 속성
            for (;;) {
                const ws = /^\s*/.exec(html.slice(i))[0];
                i += ws.length;
                if (html[i] === '>') { i++; break; }
                if (html.startsWith('/>', i)) { i += 2; el._selfClosed = true; break; }
                const a = /^([^\s=>\/]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+)))?/.exec(html.slice(i));
                if (!a) { i++; continue; }
                const v = a[2] ?? a[3] ?? a[4] ?? '';
                el.attrs.set(a[1], decode(v));
                i += a[0].length;
            }
            top().appendChild(el);
            if (VOID.has(el.localName) || el._selfClosed) continue;
            if (RAW.has(el.localName)) {
                const close = html.toLowerCase().indexOf('</' + el.localName, i);
                const end = close < 0 ? html.length : close;
                if (end > i) el.appendChild(new Text(decode(html.slice(i, end)), doc));
                i = close < 0 ? html.length : html.indexOf('>', close) + 1;
                continue;
            }
            stack.push(el);
            continue;
        }
        const next = html.indexOf('<', i + 1);
        const end = next < 0 ? html.length : next;
        const text = html.slice(i, end);
        if (text) top().appendChild(new Text(decode(text), doc));
        i = end;
    }
}

// ── 선택자 ── 쉼표 묶음 · 자손( )/자식(>) · 태그 · #id · .class · [attr] · [attr="v"] · [attr^="v"] · :checked · :not(단순).
function parseSelector(sel) {
    return splitTop(sel, ',').map(group => {
        const parts = [];
        let combinator = ' ';
        for (const tok of tokenize(group.trim())) {
            if (tok === '>') { combinator = '>'; continue; }
            parts.push({ combinator, simple: parseCompound(tok) });
            combinator = ' ';
        }
        return parts;
    });
}

function splitTop(s, ch) {
    const out = []; let depth = 0; let quote = null; let cur = '';
    for (const c of s) {
        if (quote) { if (c === quote) quote = null; cur += c; continue; }
        if (c === '"' || c === "'") { quote = c; cur += c; continue; }
        if (c === '[' || c === '(') depth++;
        if (c === ']' || c === ')') depth--;
        if (c === ch && depth === 0) { out.push(cur); cur = ''; continue; }
        cur += c;
    }
    out.push(cur);
    return out;
}

function tokenize(group) {
    const spaced = group.replace(/\s*>\s*/g, ' > ');
    return splitTop(spaced, ' ').map(t => t.trim()).filter(Boolean);
}

function parseCompound(tok) {
    const tests = [];
    let i = 0;
    const tag = /^[A-Za-z][\w-]*|^\*/.exec(tok);
    if (tag) { if (tag[0] !== '*') { const t = tag[0].toLowerCase(); tests.push(e => e.localName === t); } i = tag[0].length; }
    while (i < tok.length) {
        const rest = tok.slice(i);
        let m;
        if ((m = /^#([\w-]+)/.exec(rest))) { const id = m[1]; tests.push(e => e.getAttribute('id') === id); }
        else if ((m = /^\.([\w-]+)/.exec(rest))) { const c = m[1]; tests.push(e => e._classes().includes(c)); }
        else if ((m = /^\[([\w-]+)(?:([\^$*]?=)\s*(?:"([^"]*)"|'([^']*)'|([^\]\s]+)))?\]/.exec(rest))) {
            const [, name, op, v1, v2, v3] = m;
            const v = v1 ?? v2 ?? v3;
            tests.push(e => {
                const a = e.getAttribute(name);
                if (a == null) return false;
                if (!op) return true;
                if (op === '=') return a === v;
                if (op === '^=') return a.startsWith(v);
                if (op === '$=') return a.endsWith(v);
                return a.includes(v);
            });
        } else if ((m = /^:checked/.exec(rest))) {
            tests.push(e => !!e.checked);
        } else if ((m = /^:disabled/.exec(rest))) {
            tests.push(e => !!e.disabled || e.getAttribute('disabled') != null);
        } else if ((m = /^:empty/.exec(rest))) {
            // 진짜 DOM 은 textContent = '' 에 글 마디를 남기지 않는다 — 여기서 남는 빈 글 마디는 없는 것으로 본다.
            tests.push(e => e.childNodes.every(n => n.nodeType === 3 && n.data === ''));
        } else if ((m = /^:not\(([^)]*)\)/.exec(rest))) {
            const inner = parseCompound(m[1]);
            tests.push(e => !inner(e));
        } else {
            throw new Error('이 DOM 이 모르는 선택자: ' + tok);
        }
        i += m[0].length;
    }
    return e => tests.every(t => t(e));
}

const selectorCache = new Map();
function compiled(sel) {
    if (!selectorCache.has(sel)) selectorCache.set(sel, parseSelector(sel));
    return selectorCache.get(sel);
}

function matchParts(el, parts, k, scope) {
    if (!parts[k].simple(el)) return false;
    if (k === 0) return true;
    const comb = parts[k].combinator;
    if (comb === '>') {
        const p = el.parentNode;
        return !!(p && p.nodeType === 1 && p !== scope?.parentNode && matchParts(p, parts, k - 1, scope));
    }
    for (let p = el.parentNode; p && p.nodeType === 1; p = p.parentNode) {
        if (matchParts(p, parts, k - 1, scope)) return true;
    }
    return false;
}

export function matches(el, sel) {
    return compiled(sel).some(parts => matchParts(el, parts, parts.length - 1));
}

function specificity(sel) {
    let a = 0, b = 0, c = 0;
    const s = sel.replace(/:not\(([^)]*)\)/g, ' $1 ');
    a += (s.match(/#[\w-]+/g) || []).length;
    b += (s.match(/\.[\w-]+/g) || []).length + (s.match(/\[[^\]]+\]/g) || []).length;
    c += (s.replace(/\[[^\]]+\]/g, '').match(/(^|[\s>])[A-Za-z][\w-]*/g) || []).length;
    return a * 10000 + b * 100 + c;
}

// ── 문서 ──
export class MiniDocument {
    constructor() {
        this.nodeType = 9;
        this.listeners = {};
        this.documentElement = new Element('html', this);
        this.body = new Element('body', this);
        this.documentElement.appendChild(this.body);
        this.title = '';
        this.displayRules = [];
    }
    createElement(t) { return new Element(t, this); }
    createTextNode(t) { return new Text(t, this); }
    getElementById(id) { return descendants(this.documentElement).find(e => e.getAttribute('id') === id) || null; }
    querySelectorAll(sel) { return descendants(this.documentElement).filter(e => matches(e, sel)); }
    querySelector(sel) { return this.querySelectorAll(sel)[0] || null; }
    addEventListener(type, fn) { (this.listeners[type] = this.listeners[type] || []).push(fn); }
    removeEventListener(type, fn) { this.listeners[type] = (this.listeners[type] || []).filter(f => f !== fn); }
    dispatchEvent(ev) { (this.listeners[ev.type] || []).slice().forEach(fn => fn(ev)); return true; }
    contains(n) { return this.documentElement.contains(n); }
    /**
     * 사건 하나 — 대상에서 조상으로 올라가며 요소에 건 손잡이를 부르고 문서에 건 손잡이에서 끝난다(bubble 만, capture 는 없다).
     * stopPropagation 이면 거기서 멈춘다. 손잡이들이 돌려준 것(async 면 Promise)을 모두 기다린다.
     */
    dispatch(type, target, extra) {
        let stopped = false;
        const ev = { type, target, button: 0, detail: 1, metaKey: false, ctrlKey: false, shiftKey: false, defaultPrevented: false,
            preventDefault() { this.defaultPrevented = true; }, stopPropagation() { stopped = true; }, ...extra };
        const results = [];
        for (let node = target; node && !stopped; node = node.parentNode) {
            ev.currentTarget = node;
            (node.listeners?.[type] || []).slice().forEach(fn => results.push(fn(ev)));
        }
        if (!stopped && target !== this) (this.listeners[type] || []).slice().forEach(fn => results.push(fn(ev)));
        return Promise.all(results);
    }

    /** CSS 파일에서 display 를 정하는 규칙 중 {@code keep} 에 걸리는 선택자만 읽는다(@media 안은 읽지 않는다). */
    loadDisplayRules(cssUrl, keep) {
        const css = fs.readFileSync(cssUrl, 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
        let order = this.displayRules.length;
        let depth = 0; let cursor = 0;
        for (let i = 0; i < css.length; i++) {
            if (css[i] === '{') {
                const head = css.slice(cursor, i).trim();
                if (head.startsWith('@')) { depth++; cursor = i + 1; continue; }
                const close = css.indexOf('}', i);
                const body = css.slice(i + 1, close);
                if (depth === 0) {
                    const d = /(?:^|;)\s*display\s*:\s*([^;!]+)/.exec(body);
                    if (d) {
                        for (const sel of splitTop(head, ',').map(s => s.trim()).filter(Boolean)) {
                            if (!keep(sel)) continue;
                            this.displayRules.push({ sel, display: d[1].trim(), spec: specificity(sel), order: order++ });
                        }
                    }
                }
                i = close; cursor = close + 1;
            } else if (css[i] === '}') { depth = Math.max(0, depth - 1); cursor = i + 1; }
        }
    }

    /** 이 요소 하나의 display — 읽은 규칙만으로 정한다(규칙이 없으면 null). */
    displayOf(el) {
        let best = null;
        for (const r of this.displayRules) {
            if (!matches(el, r.sel)) continue;
            if (!best || r.spec > best.spec || (r.spec === best.spec && r.order > best.order)) best = r;
        }
        return best ? best.display : null;
    }

    /** 보이는가 — 자신과 조상 어디에도 display:none·hidden 이 없다. 문서에 붙어 있어야 한다. */
    isShown(el) {
        if (!this.documentElement.contains(el)) return false;
        for (let c = el; c && c.nodeType === 1; c = c.parentNode) {
            if (c.hasAttribute('hidden') || c._classes().includes('hidden')) return false;
            if (this.displayOf(c) === 'none') return false;
        }
        return true;
    }
}

export function parseFragment(doc, html) {
    const holder = new Element('div', doc);
    parseInto(holder, html, doc);
    return holder;
}
