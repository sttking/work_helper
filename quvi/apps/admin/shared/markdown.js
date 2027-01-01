/**
 * marked 안전 설정 — admin part 와 chat part 가 같은 marked(`shared-js/vendor/marked.min.js`)와 이 파일 하나를 쓴다.
 *
 * <p>계약: markdown 을 그리는 곳은 `marked.parse` 전에 `QuviMarkdown.secure(marked)` 를 부른다(같은 marked 에
 * 여러 번 불러도 한 번만 건다). 그 뒤로 markdown 속 HTML 은 속성 없는 `<br>` 외에는 글자로 보이고, link·image 주소는 http·https·mailto
 * 와 scheme 없는 상대 주소(`/`·`#`·`?`·경로)만 남는다 — 그 밖의 주소는 글자만 남긴다.
 *
 * <p>image 는 이 서버 안의 주소(scheme 도 host 도 없는 상대 주소)만 `<img>` 로 그린다. 바깥 주소는 그리는 순간 브라우저가
 * 그 host 로 요청을 보내 주소의 querystring 이 새므로, 글자(alt)를 단 링크로만 남겨 사람이 눌러야 열린다.
 *
 * <p>같은 설정이 한글 앞에서 닫는 굵게(`**"값"**을`)도 건다 — 화면마다 따로 걸면 한 곳이 빠진다.
 *
 * <p>함정: 우리 code 가 만든 HTML 조각을 markdown 원문에 섞어 넣으면 그것도 글자로 보인다. 화면 조각은
 * 렌더 결과 밖에서 DOM 으로 붙인다. 이 설정을 건 뒤 `renderer.html`·`link`·`image` 를 다시 덮어쓰지 않는다.
 *
 * classic script 다 — admin part 는 전역으로, chat part 의 ES 모듈은 `window.QuviMarkdown` 으로 읽는다.
 */
(function (root) {
    'use strict';

    var SAFE_SCHEME = /^(https?|mailto):/i;
    var ANY_SCHEME = /^[a-z][a-z0-9+.\-]*:/i;
    // LLM 이 표 칸 줄바꿈에 흔히 쓴다 — 글자로 보이면 답이 깨진다. 속성이 붙을 자리가 없는 형태만 통과한다.
    var BARE_BR = /^<br ?\/?>$/i;
    var secured = typeof WeakSet === 'function' ? new WeakSet() : null;

    function escapeHtml(text) {
        return QuviEscape.escapeHtml(text);
    }

    // 허용되지 않으면 null. 돌려준 값은 escapeHtml 을 거쳐 속성에 넣는다 — `&#106;avascript:` 같은
    // entity 를 그대로 두면 브라우저가 속성을 읽으며 풀어 scheme 이 바뀐다.
    function safeUrl(href) {
        if (href == null) return null;
        var url;
        try {
            url = encodeURI(String(href)).replace(/%25/g, '%');
        } catch (e) {
            return null;
        }
        // 브라우저는 탭·줄바꿈을 지우고 앞뒤 제어문자·공백을 걷은 뒤 scheme 을 읽는다 — 같은 정규화로 판정한다.
        var normalized = url.replace(/[\t\n\r]/g, '').replace(/^[\u0000- ]+/, '');
        if (ANY_SCHEME.test(normalized) && !SAFE_SCHEME.test(normalized)) return null;
        return url;
    }

    // safeUrl 을 통과한 주소가 다른 host 를 가리키는가 — scheme 이 있거나(`https:`) `//host` 처럼 scheme 만 빠진 주소.
    // 브라우저는 `\` 도 `/` 로 읽지만 safeUrl 의 encodeURI 가 `%5C` 로 바꿔 경로 글자가 된다.
    function pointsOutside(url) {
        return ANY_SCHEME.test(url) || url.indexOf('//') === 0;
    }

    // v12 는 위치 인자로, v13 이후는 token 객체 하나로 부른다. v12 의 title·alt 는 lexer 가 이미 escape 해서
    // 넘기고 v13 이후는 원문이다 — 그래서 escape 여부가 갈린다.
    function isToken(arg) {
        return arg !== null && typeof arg === 'object';
    }

    function titleAttr(title, raw) {
        if (!title) return '';
        return ' title="' + (raw ? escapeHtml(title) : title) + '"';
    }

    function build(options) {
        var target = options && options.linkTarget;
        var targetAttr = target ? ' target="' + escapeHtml(target) + '" rel="noopener noreferrer"' : '';
        return {
            html: function (arg, block) {
                var token = isToken(arg);
                var text = token ? arg.text : arg;
                var isBlock = token ? arg.block : block;
                var trimmed = String(text || '').trim();
                if (BARE_BR.test(trimmed)) return '<br>';
                return isBlock ? '<p>' + escapeHtml(trimmed) + '</p>\n' : escapeHtml(text);
            },
            link: function (arg, title, text) {
                var token = isToken(arg);
                var href = token ? arg.href : arg;
                var inner = token ? this.parser.parseInline(arg.tokens) : text;
                var url = safeUrl(href);
                if (url === null) return inner;
                return '<a href="' + escapeHtml(url) + '"' + titleAttr(token ? arg.title : title, token)
                    + targetAttr + '>' + inner + '</a>';
            },
            image: function (arg, title, text) {
                var token = isToken(arg);
                var href = token ? arg.href : arg;
                var alt = token ? escapeHtml(arg.text) : (text || '');
                var url = safeUrl(href);
                if (url === null) return alt;
                if (pointsOutside(url)) {
                    if (/^mailto:/i.test(url)) return alt;
                    return '<a href="' + escapeHtml(url) + '"' + targetAttr + '>' + (alt || escapeHtml(url)) + '</a>';
                }
                return '<img src="' + escapeHtml(url) + '" alt="' + alt + '"'
                    + titleAttr(token ? arg.title : title, token) + '>';
            }
        };
    }

    // 닫는 ** 앞이 문장부호이고 바로 뒤가 한글이면(**"우유"**입니다) CommonMark 는 닫는 표시로 보지 않아 별표가 글자로
    // 남는다. 그 경우만 굵게로 닫고 나머지는 기본 규칙에 맡긴다. 안의 ** 는 넘지 않는다 — 넘으면 앞의 짝(**a** 와 …)을
    // 잘못 묶는다.
    var STRONG_BEFORE_HANGUL = {
        name: 'strongBeforeHangul',
        level: 'inline',
        start: function (src) {
            var i = src.indexOf('**');
            return i < 0 ? undefined : i;
        },
        tokenizer: function (src) {
            var m = /^\*\*(?!\s)((?:[^*\n]|\*(?!\*))+?)\*\*(?=[\u1100-\u11FF\u3130-\u318F\uAC00-\uD7AF\u4E00-\u9FFF])/.exec(src);
            if (!m || /\s$/.test(m[1])) return undefined;
            return { type: 'strong', raw: m[0], text: m[1], tokens: this.lexer.inlineTokens(m[1]) };
        }
    };

    // options.linkTarget: link 를 새 창으로 열 때 '_blank'.
    function secure(marked, options) {
        if (!marked || typeof marked.use !== 'function') return false;
        if (secured ? secured.has(marked) : marked.__quviSecured) return true;
        marked.use({ renderer: build(options), extensions: [STRONG_BEFORE_HANGUL] });
        if (secured) secured.add(marked); else marked.__quviSecured = true;
        return true;
    }

    root.QuviMarkdown = { secure: secure, safeUrl: safeUrl };
})(typeof window !== 'undefined' ? window : globalThis);
