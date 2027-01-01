// 보고서 문서 맨 앞에서 도는 WebRTC 가드 — 화면의 보고서 iframe 과 내려받는 HTML 파일이 같은 이 파일을 싣는다.
// WebRTC(ICE 의 STUN·TURN)는 CSP 의 어느 지시어로도 막히지 않아(Chromium 은 webrtc 'block' 을 무시한다) 보고서
// 스크립트가 고른 주소로 UDP 를 보낼 수 있다. 이 가드는 그 문턱을 올릴 뿐 보장이 아니다 — 확실한 통제는 네트워크다.
// DNS 미리 풀기(<link rel=dns-prefetch>)와 미리 연결도 CSP 가 가르지 않아 같은 입구에서 뗀다 — 문서의 x-dns-prefetch-control
// 이 주된 걸림이고 이 가드는 그 뒤의 문턱이다.
//
// ⛔ 모듈이 아니다 — 글 그대로 문서에 심긴다. 보고서 스크립트보다 먼저 돌아야 하므로 다른 무엇도 기다리지 않는다.
(function () {
    'use strict';
    var define = Object.defineProperty;
    ['RTCPeerConnection', 'webkitRTCPeerConnection', 'RTCDataChannel', 'RTCSessionDescription', 'RTCIceCandidate']
        .forEach(function (name) {
            try { define(window, name, { value: undefined, configurable: false, writable: false }); } catch (e) { /* 없음 */ }
        });

    // 하위 frame 은 지운 생성자를 새로 가진 창이라 들이지 않는다. about:srcdoc 은 CSP 의 frame-src 가 막지 않는다.
    // 붙는 순간 창이 생기고(빈 iframe 은 붙는 자리에서 load 까지 돈다) 붙인 스크립트가 같은 task 안에서 그 창을 쓸 수 있어,
    // observer 로는 늦다 — 붙이는 입구에서 먼저 걸러 내고 frame element 에서 창으로 가는 길도 닫는다. observer 는 이 입구들이
    // 놓친 길로 들어온 것을 뒤늦게 지우는 뒷문이고, 그 사이 window[n] 으로 그 창에 닿는 길은 닫지 못한다.
    // link 는 창은 아니지만 주소를 미리 풀거나 연결하는 힌트라 frame 과 같은 입구에서 같이 거른다.
    var FRAMES = 'iframe,frame,object,embed,link[rel~="dns-prefetch" i],link[rel~="preconnect" i],link[rel~="prefetch" i]';
    var FRAME_TAGS = ['<iframe', '<frame', '<object', '<embed', '<link'];
    // 보고서 스크립트가 prototype 을 고쳐 걸름을 비켜 가지 못하게, 걸름이 쓰는 DOM 기능은 여기서 미리 잡아 둔다.
    var apply = Reflect.apply, own = Object.getOwnPropertyDescriptor;
    var nodeType = own(Node.prototype, 'nodeType').get, parentOf = own(Node.prototype, 'parentNode').get;
    var childNodes = own(Node.prototype, 'childNodes').get, cloneNode = Node.prototype.cloneNode;
    var listLength = own(NodeList.prototype, 'length').get, listItem = NodeList.prototype.item;
    var matches = Element.prototype.matches, removeNode = Element.prototype.remove;
    var createElement = Document.prototype.createElement, hostOf = own(ShadowRoot.prototype, 'host').get;
    var lower = String.prototype.toLowerCase, indexOf = String.prototype.indexOf;
    var finders = { 1: Element.prototype.querySelectorAll, 9: Document.prototype.querySelectorAll,
        11: DocumentFragment.prototype.querySelectorAll };

    function kindOf(v) {
        if (v === null || typeof v !== 'object') return 0;
        try { return apply(nodeType, v, []); } catch (e) { return 0; }
    }
    function isFrame(v) { return kindOf(v) === 1 && apply(matches, v, [FRAMES]); }
    function toArray(list) {
        var out = [];
        for (var i = 0, n = apply(listLength, list, []); i < n; i++) out[i] = apply(listItem, list, [i]);
        return out;
    }
    function strip(v) {
        var find = finders[kindOf(v)];
        if (!find) return;
        var found = toArray(apply(find, v, [FRAMES]));
        for (var i = 0; i < found.length; i++) apply(removeNode, found[i], []);
    }
    function namesFrame(html) {
        var text = apply(lower, html, []);
        for (var i = 0; i < FRAME_TAGS.length; i++) if (apply(indexOf, text, [FRAME_TAGS[i]]) >= 0) return true;
        return false;
    }

    function sweep(node) {
        if (kindOf(node) !== 1) return;
        if (isFrame(node)) { apply(removeNode, node, []); return; }
        strip(node);
        if (node.shadowRoot) watch(node.shadowRoot);
    }
    function watch(root) {
        new MutationObserver(function (records) {
            records.forEach(function (r) {
                if (r.type === 'attributes') sweep(r.target); else r.addedNodes.forEach(sweep);
            });
        }).observe(root, { childList: true, subtree: true, attributes: true, attributeFilter: ['rel'] });
        strip(root);
    }
    watch(document);

    ['HTMLIFrameElement', 'HTMLFrameElement', 'HTMLObjectElement'].forEach(function (type) {
        var proto = window[type] && window[type].prototype;
        ['contentWindow', 'contentDocument'].forEach(function (name) {
            if (proto && own(proto, name)) define(proto, name, { get: function () { return null; }, configurable: false });
        });
    });

    // node 로 붙이는 입구: frame 은 붙이지 않고 돌려주고, 붙이는 node 아래의 frame 은 떼어 낸다. at < 0 이면 인자 전부가 node 다.
    function guard(proto, name, at) {
        var orig = proto && proto[name];
        if (typeof orig !== 'function') return;
        define(proto, name, {
            value: function () {
                var args = [];
                for (var i = 0; i < arguments.length; i++) {
                    var arg = arguments[i];
                    if (at < 0 || i === at) {
                        if (isFrame(arg)) { if (at < 0) continue; return arg; }
                        strip(arg);
                    }
                    args[args.length] = arg;
                }
                return apply(orig, this, args);
            },
            configurable: false, writable: false
        });
    }
    ['appendChild', 'insertBefore', 'replaceChild'].forEach(function (name) { guard(Node.prototype, name, 0); });
    ['insertNode', 'surroundContents'].forEach(function (name) { guard(Range.prototype, name, 0); });
    guard(Element.prototype, 'insertAdjacentElement', 1);
    [Element, Document, DocumentFragment].forEach(function (type) {
        ['append', 'prepend', 'replaceChildren'].forEach(function (name) { guard(type.prototype, name, -1); });
    });
    [Element, CharacterData, DocumentType].forEach(function (type) {
        ['before', 'after', 'replaceWith'].forEach(function (name) { guard(type.prototype, name, -1); });
    });
    // node 를 받는 setter 도 붙이는 입구다 — document.body 는 frameset 을, 표의 caption·tHead·tFoot 는 그 아래 tree 째 붙인다.
    function guardSetter(proto, name) {
        var desc = proto && own(proto, name);
        if (!desc || !desc.set) return;
        var set = desc.set;
        define(proto, name, {
            get: desc.get,
            set: function (node) { strip(node); apply(set, this, [node]); },
            configurable: false
        });
    }
    guardSetter(Document.prototype, 'body');
    ['caption', 'tHead', 'tFoot'].forEach(function (name) {
        guardSetter(window.HTMLTableElement && HTMLTableElement.prototype, name);
    });

    // 글로 붙이는 입구: frame 이 적힌 글은 떨어진 같은 종류의 element 안에서 먼저 parse 해 frame 을 떼고 그 node 를 옮긴다 —
    // 떨어진 frame 은 창이 없다. 글을 다시 직렬화해 넘기면 다시 parse 할 때 frame 이 되살아나는 글이 있다.
    var innerSet = own(Element.prototype, 'innerHTML').set, E = Element.prototype;
    var adjacent = Object.create(null);
    adjacent.beforebegin = E.before; adjacent.afterbegin = E.prepend; adjacent.beforeend = E.append; adjacent.afterend = E.after;
    function text(html) { return html === null ? '' : '' + html; }
    function parsed(context, html) {
        var box = apply(cloneNode, context, [false]);
        apply(innerSet, box, [html]);
        strip(box);
        return toArray(apply(childNodes, box, []));
    }
    // 그 node 가 선 자리의 parse 문맥 — 부모가 없거나 문서면 null(원래 setter 가 그대로 처리한다).
    function contextAt(node) {
        var parent = apply(parentOf, node, []), kind = kindOf(parent);
        return kind === 1 ? parent : kind === 11 ? apply(createElement, document, ['body']) : null;
    }
    function setter(proto, name, set) {
        var desc = own(proto, name), orig = desc.set;
        define(proto, name, {
            get: desc.get,
            set: function (html) {
                html = text(html);
                if (!namesFrame(html)) return apply(orig, this, [html]);
                set(this, html, orig);
            },
            configurable: false
        });
    }
    setter(Element.prototype, 'innerHTML', function (el, html, orig) {
        // template 의 글은 inert 한 content 로 간다 — 그 content 를 붙일 때 node 입구가 거른다.
        if (apply(matches, el, ['template'])) return apply(orig, el, [html]);
        apply(E.replaceChildren, el, parsed(el, html));
    });
    setter(ShadowRoot.prototype, 'innerHTML', function (root, html) {
        apply(DocumentFragment.prototype.replaceChildren, root, parsed(apply(hostOf, root, []), html));
    });
    setter(Element.prototype, 'outerHTML', function (el, html, orig) {
        var context = contextAt(el);
        if (!context) return apply(orig, el, [html]);
        apply(E.replaceWith, el, parsed(context, html));
    });
    var insertAdjacentHTML = E.insertAdjacentHTML;
    define(E, 'insertAdjacentHTML', {
        value: function (where, html) {
            html = text(html);
            if (!namesFrame(html)) return apply(insertAdjacentHTML, this, [where, html]);
            var position = apply(lower, text(where), []), put = adjacent[position];
            var context = position === 'afterbegin' || position === 'beforeend' ? this : contextAt(this);
            // 잘못된 위치·부모 없음·문서 바로 아래는 원래 함수가 예외를 던지게 둔다 — frame 이 적힌 글은 넘기지 않는다.
            if (!put || !context) return apply(insertAdjacentHTML, this, [where, '']);
            apply(put, this, parsed(context, html));
        },
        configurable: false, writable: false
    });
    var execCommand = Document.prototype.execCommand;
    if (typeof execCommand === 'function') {
        define(Document.prototype, 'execCommand', {
            value: function (command, ui, value) {
                if (apply(lower, '' + command, []) !== 'inserthtml') return apply(execCommand, this, arguments);
                value = text(value);
                return namesFrame(value) ? false : apply(execCommand, this, ['insertHTML', ui, value]);
            },
            configurable: false, writable: false
        });
    }

    // 문서의 observer 는 shadow root 안을 보지 못한다 — 만드는 자리에서 그 root 도 지켜본다.
    var attach = Element.prototype.attachShadow;
    define(Element.prototype, 'attachShadow', {
        value: function (init) { var root = attach.call(this, init); watch(root); return root; },
        configurable: false, writable: false
    });
    // 선언형 shadow root(<template shadowrootmode>)를 만드는 파서 입구 — 닫힌 root 는 밖에서 닿을 수 없어 입구를 닫는다.
    // 보고서 글 자체에 적힌 것은 심기 전에 속성 이름을 바꿔 둔다(ReportStandaloneHtml·canvas-iframe.js).
    function close(target, name) {
        if (target && name in target) define(target, name, { value: undefined, configurable: false, writable: false });
    }
    close(Element.prototype, 'setHTMLUnsafe');
    close(ShadowRoot.prototype, 'setHTMLUnsafe');
    close(Document, 'parseHTMLUnsafe');
    close(Document.prototype, 'write');
    close(Document.prototype, 'writeln');
})();
