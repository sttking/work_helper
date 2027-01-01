// What a page the conversation made says to its host: it hands over a port (the one postMessage an app makes), answers
// initialize, and tells the host how tall the page is, so the console's frame is as tall as the page and the app leaves
// `waiting`. The page is written without a host: the Canvas puts this file at the head of a draft, and the save at the head
// of the index.html of the app it becomes, so the page asks its host the same way before and after it is saved.
//
// The page's own code asks with `window.quvi.request(method, params)`, a Promise of the MCP Apps result: `tools/call` and
// `ui/download-file`. It rejects when the host refuses and where there is no host.
//
// It offers what it can do with `window.quvi.registerTool(name, { description, inputSchema }, run)`: while the page is open the
// host lists these and calls them, and `run(args)` returns what the caller should read. It returns a function that takes the
// tool away. `walk: { label, steps: [{ title, args }] }` beside them says that the page can be gone through by calling this tool
// with each step's `args` in turn: the host then has a button named `label` that has its voice do so.
//
// ⛔ Not a module, and no address in it: a classic <script> the save adds, which a draft's own scan must not read as a
// reference from outside.
(function () {
    'use strict';

    var fragment = new URLSearchParams(String(location.hash || '').replace(/^#/, ''));
    var nonce = fragment.get('nonce');
    var host = fragment.get('host');
    var quvi = window.quvi = window.quvi || {};
    // Opened outside the console there is no host to ask, and the page is shown as it is.
    if (!nonce || !host || window.parent === window) {
        quvi.request = function () { return Promise.reject(new Error('this page can ask only inside the console')); };
        quvi.registerTool = function () { return function () {}; };
        return;
    }

    var channel = new MessageChannel();
    var port = channel.port1;
    var nextId = 1;
    var lastHeight = -1;
    var started = false;
    var frame = 0;
    var waiting = {};
    var tools = Object.create(null);

    function post(message) {
        port.postMessage(message);
    }

    // The page's own height, never the frame's: reading the frame's would keep the page as tall as it already is.
    function pageHeight() {
        var body = document.body;
        var root = document.documentElement;
        return Math.ceil(Math.max(body ? body.scrollHeight : 0, root ? root.scrollHeight : 0));
    }

    function report() {
        frame = 0;
        if (!started) return;
        var height = pageHeight();
        if (height === lastHeight) return;
        lastHeight = height;
        post({ jsonrpc: '2.0', method: 'ui/notifications/size-changed', params: { height: height } });
    }

    function schedule() {
        if (!frame) frame = requestAnimationFrame(report);
    }

    // The key that calls the voice does not leave this frame by itself. That key alone is told of, and stopped here.
    var voiceKey = '';
    var voiceCode = '';

    function onKey(event) {
        if (!event.isTrusted || !started) return;
        if (event.type === 'keyup') {
            if (event.code !== voiceCode) return;
            voiceCode = '';
            event.preventDefault();
            post({ jsonrpc: '2.0', method: 'quvi/notifications/voice-key', params: { down: false } });
            return;
        }
        var keys = (event.ctrlKey ? 'Ctrl+' : '') + (event.altKey ? 'Alt+' : '') + (event.shiftKey ? 'Shift+' : '') + (event.metaKey ? 'Meta+' : '')
            + event.code.replace(/^(Key|Digit)/, '');
        if (!voiceKey || keys !== voiceKey) return;
        event.preventDefault();
        event.stopPropagation();
        if (event.repeat || voiceCode) return;
        voiceCode = event.code;
        post({ jsonrpc: '2.0', method: 'quvi/notifications/voice-key', params: { down: true } });
    }

    // The key's end is told where the keyboard went, and never here.
    function onLeft(event) {
        if (!event.isTrusted || !voiceCode) return;
        voiceCode = '';
        post({ jsonrpc: '2.0', method: 'quvi/notifications/voice-key', params: { down: false, left: true } });
    }

    window.addEventListener('keydown', onKey, true);
    window.addEventListener('keyup', onKey, true);
    window.addEventListener('blur', onLeft);

    function show(context) {
        if (context && context.voiceKey !== undefined) voiceKey = String(context.voiceKey);
        if (context && context.theme !== undefined) document.documentElement.setAttribute('data-theme', String(context.theme));
    }

    function toolsChanged() {
        if (started) post({ jsonrpc: '2.0', method: 'notifications/tools/list_changed' });
    }

    quvi.registerTool = function (name, about, run) {
        var tool = tools[name] = { about: about || {}, run: run };
        toolsChanged();
        return function () {
            if (tools[name] !== tool) return;
            delete tools[name];
            toolsChanged();
        };
    };

    function listTools(id) {
        post({ jsonrpc: '2.0', id: id, result: { tools: Object.keys(tools).map(function (name) {
            var about = tools[name].about;
            var tool = { name: name, description: about.description || '', inputSchema: about.inputSchema || { type: 'object' } };
            if (about.walk) tool._meta = { 'quvi/walk': about.walk };
            return tool;
        }) } });
    }

    function callTool(id, params) {
        var tool = tools[params && params.name];
        if (!tool) {
            post({ jsonrpc: '2.0', id: id, error: { code: -32602, message: 'Unknown tool' } });
            return;
        }
        Promise.resolve().then(function () { return tool.run(params.arguments || {}); }).then(function (value) {
            var text = value === undefined ? 'done' : typeof value === 'string' ? value : JSON.stringify(value);
            post({ jsonrpc: '2.0', id: id, result: { content: [{ type: 'text', text: text }] } });
        }).catch(function (error) {
            post({ jsonrpc: '2.0', id: id, result: { isError: true, content: [{ type: 'text', text: String((error && error.message) || error) }] } });
        });
    }

    port.onmessage = function (event) {
        var m = event.data;
        if (!m || typeof m !== 'object') return;
        if (m.method === 'ui/notifications/host-context-changed') {
            show(m.params);
        } else if (m.method === 'ui/resource-teardown' && m.id !== undefined) {
            post({ jsonrpc: '2.0', id: m.id, result: {} });
        } else if (m.method === 'tools/list' && m.id !== undefined) {
            listTools(m.id);
        } else if (m.method === 'tools/call' && m.id !== undefined) {
            callTool(m.id, m.params);
        } else if (m.id === initializeId && m.result !== undefined) {
            show(m.result && m.result.hostContext);
            started = true;
            post({ jsonrpc: '2.0', method: 'ui/notifications/initialized' });
            report();
        } else if (waiting[m.id]) {
            var asked = waiting[m.id];
            delete waiting[m.id];
            if (m.error) asked.reject(Object.assign(new Error(String(m.error.message)), { code: m.error.code }));
            else asked.resolve(m.result);
        }
    };

    quvi.request = function (method, params) {
        return new Promise(function (resolve, reject) {
            var id = nextId++;
            post({ jsonrpc: '2.0', id: id, method: String(method), params: params });
            // After the post: what the port cannot carry throws there, and nothing is left waiting for an answer.
            waiting[id] = { resolve: resolve, reject: reject };
        });
    };

    var initializeId = nextId++;
    parent.postMessage({ type: 'qp-port', nonce: nonce }, host, [channel.port2]);
    post({ jsonrpc: '2.0', id: initializeId, method: 'ui/initialize',
        params: { protocolVersion: '2026-01-26', appInfo: { name: 'draft', version: '1' },
            appCapabilities: { tools: { listChanged: true } } } });

    // The frame cannot open a tab itself, so a link that asks for one is handed to the host, which asks the person and opens it.
    function openLink(href) {
        if (started) post({ jsonrpc: '2.0', id: nextId++, method: 'ui/open-link', params: { url: href } });
    }

    document.addEventListener('click', function (event) {
        var node = event.target;
        var anchor = node && node.closest ? node.closest('a[href]') : null;
        if (event.defaultPrevented || !anchor || anchor.target !== '_blank') return;
        if (anchor.protocol !== 'https:' && anchor.protocol !== 'http:') return;
        event.preventDefault();
        openLink(anchor.href);
    }, true);

    window.open = function (address) {
        try {
            openLink(new URL(String(address), location.href).href);
        } catch (e) {
            // not an address: nothing to open
        }
        return null;
    };

    // A page grows when its data arrives and when the width changes; both move the page's own size.
    function watch() {
        if (typeof ResizeObserver === 'function') {
            var observer = new ResizeObserver(schedule);
            observer.observe(document.documentElement);
            if (document.body) observer.observe(document.body);
        }
        window.addEventListener('load', schedule);
        schedule();
    }
    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', watch);
    else watch();
})();
