// 콘솔이 보이는 페이지를 파일로 — 콘솔이 페이지 머리 맨 앞에 얹는 script 의 앞부분이다. 저장한 앱에는 quring-web 이 내줄 때(PageReader),
// Canvas 의 초안에는 그릴 때(canvas-iframe.ts) 얹으므로, 이것이 생기기 전에 저장한 앱에도 있고 번들은 그대로다.
//
// 뒤에 page-pdf.js·report-layout.js·report-actions.js 가 한 함수 안에 이어 붙는다. 넷이 함께 보는 것은 그 함수의 `quviPageFiles` 하나뿐이다
// ({css, canvas}). 화면을 고르고 미리 보는 일은 report-actions.js 가, PDF 를 그리는 일은 page-pdf.js 가 하고, 여기서는 콘솔과 말한다.
//
// 콘솔은 창 메시지 {type: 'quring-page-files', formats, title, lang, theme, sight} 와 포트 하나를 준다. 그 포트로
//   콘솔 → 페이지: {id, make: 'pptx'|'pdf'|'html', now, add} · {sight} · {theme} · {answer, ...}
//   페이지 → 콘솔: {own} · {ask, call: {name, arguments}} · {ask, read: 앱의 파일 주소} · {ask, save: resource} · {done, ...}
// 도구를 부르고 파일을 저장하는 것은 콘솔이다. 페이지의 코드가 이 포트를 얻어도 제 화면을 파일로 만들어 달라고 할 수 있을 뿐이고, 저장은
// 콘솔이 사람에게 묻는다.
//
// ⛔ 모듈이 아니다. 어떤 페이지에든 서므로 옛 문법으로 쓴다.
(function () {
    'use strict';

    var shell = quviPageFiles;
    var consoleOrigin = new URLSearchParams(String(location.hash || '').replace(/^#/, '')).get('host');
    if (!consoleOrigin || window.parent === window) return;

    var port = null;
    var nextAsk = 1;
    var asked = {};
    var actions = null;
    var hand = null;
    var context = {};
    var listeners = [];

    // 보고서에서 옮긴 앱은 호스트를 부르는 손을 제 report-actions.js 에 건넨다(report-compat.js). 저장한 때의 사본이 아니라 이 파일의 것이
    // 받아야 새 형식이 옛 앱에도 선다 — 손이 놓이는 그 한 번만 지켜본다.
    var define = Object.defineProperty;
    function watched(target, name, how) {
        if (target !== window || name !== '__qvReportActions' || !how || typeof how.value !== 'function') return define(target, name, how);
        stopWatching();
        hand = how.value();
        actions = shell.begin(hand);
        return target;
    }
    function stopWatching() {
        if (Object.defineProperty === watched) Object.defineProperty = define;
    }
    Object.defineProperty = watched;
    document.addEventListener('DOMContentLoaded', stopWatching);

    function ask(message) {
        return new Promise(function (resolve, reject) {
            if (!port) {
                reject(new Error('the console has not asked for a file'));
                return;
            }
            var id = nextAsk++;
            asked[id] = { resolve: resolve, reject: reject };
            message.ask = id;
            port.postMessage(message);
        });
    }

    // report-actions.js 가 콘솔에 부탁하는 길. `formats` 는 콘솔이 말하기 전에는 null 이다.
    shell.desk = {
        formats: null,
        canvas: shell.canvas === true,
        call: function (name, args) { return ask({ call: { name: name, arguments: args } }); },
        // → data: 주소. 갇힌 페이지는 곁의 파일을 쓰면서도 그 내용은 읽지 못한다.
        read: function (url) { return ask({ read: url }); },
        save: function (resource) { return ask({ save: resource }); }
    };

    // 보고서가 아닌 페이지의 손 — 갱신할 것도 받은 dataset 도 없다.
    function plainHand() {
        return {
            ready: Promise.resolve(),
            title: context.title || '',
            endpoints: function () { return []; },
            loading: function () { return false; },
            received: function () { return {}; },
            context: function () { return context; },
            onContext: function (fn) { listeners.push(fn); }
        };
    }

    function done(id, result) {
        port.postMessage(Object.assign({ done: id }, result));
    }

    function hear(message) {
        if (message.answer !== undefined) {
            var one = asked[message.answer];
            delete asked[message.answer];
            if (!one) return;
            if (message.error !== undefined) one.reject(new Error(String(message.error)));
            else one.resolve(message.result);
        } else if (message.sight) {
            actions.sight(message.sight);
        } else if (message.theme) {
            context.theme = message.theme;
            listeners.forEach(function (fn) { fn(context); });
        } else if (message.make) {
            Promise.resolve().then(function () { return actions.make(message.make, message); }).then(
                function (result) { done(message.id, result || {}); },
                function (error) { done(message.id, { error: String((error && error.message) || error) }); });
        }
    }

    window.addEventListener('message', function (e) {
        var told = e.data;
        if (e.source !== window.parent || e.origin !== consoleOrigin || !told || told.type !== 'quring-page-files' || !e.ports[0]) return;
        // 페이지의 코드는 이 말을 듣지 못한다.
        e.stopImmediatePropagation();
        if (port) port.close();
        port = e.ports[0];
        context = { title: told.title, lang: told.lang, theme: told.theme };
        shell.desk.formats = Array.isArray(told.formats) ? told.formats : [];
        if (!actions) actions = shell.begin(plainHand());
        port.onmessage = function (m) { if (m.data) hear(m.data); };
        actions.formatsChanged();
        if (told.sight) actions.sight(told.sight);
        port.postMessage({ own: hand !== null && !shell.desk.canvas });
    }, true);
})();
