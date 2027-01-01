// An app made from a report runs the report's document unchanged; this file stands where the report screen stood around
// it. It answers the calls that document made — a dataset read (`fetch('/api/datasets/dataset_N[?name=value…]')`, which the
// document's `quvi.endpoint` also makes) and the write it embeds (`quvi.write`, over `window.__qvBridge`) — through the app's
// host, in the shapes the report screen answered: a read with ReadDataEndpoint, which only reads and so is never put to the
// person, and a write with CallDataEndpoint, which is. It answers nothing a report document
// never asked: any other address is refused as before, and the screen's own messages (a look, a control step, a key, a
// context menu) have nobody to reach here. Of the keys it tells the host of one, the key that calls the voice.
//
// The report screen's own actions — refresh and Share — are report-actions.js's; this file hands it, once, the few host calls
// they make (`window.__qvReportActions`, below).
//
// ⛔ Not a module: a classic <script> at the head start of the app's index.html, right after report-datasets.js and before any
// script the report's author wrote — it must hold `fetch` and `__qvBridge` before they run, and read the dataset table before
// they can change it.
(function () {
    'use strict';

    // The data surface's most rows per call, and the most rows of one result its windows reach.
    var MAX_ROWS = 1000;
    var MAX_READ_ROWS = 10000;
    // A read that joins windows starts again from the first when the result under them changed; this many tries in all.
    var READ_TRIES = 3;
    var MAX_VALUES = 20;
    var DATASET_ADDRESS = /^\/api\/datasets\/dataset_(\d+)(?:\?(.*))?$/;
    var NUMERIC_COLUMN_TYPES = ['TINYINT', 'SMALLINT', 'INTEGER', 'BIGINT', 'HUGEINT', 'UTINYINT', 'USMALLINT', 'UINTEGER',
        'UBIGINT', 'UHUGEINT', 'DECIMAL', 'REAL', 'DOUBLE'];
    var PLAIN_DECIMAL = /^[+-]?(\d+(\.\d*)?|\.\d+)([eE][+-]?\d+)?$/;
    // The chart kit's words in the screen's language — the report screen handed them from its own i18n.
    var KIT_WORDS = {
        ko: { empty: '데이터 없음', truncated: '앞 {0}행만 표시', truncatedOf: '앞 {0}행만 표시 · 전체 {1}행',
            noTotal: '잘린 데이터라 합계를 내지 않았습니다', total: '합계', units: '조:1e12,억:1e8,만:1e4' },
        en: { empty: 'No data', truncated: 'Showing the first {0} rows', truncatedOf: 'Showing the first {0} of {1} rows',
            noTotal: 'Not totalled: the data is truncated', total: 'Total', units: 'B:1e9,M:1e6,K:1e3' }
    };
    var CONSOLE_CHROME_PX = 240;
    var MIN_HEIGHT_PX = 480;
    var MAX_HEIGHT_PX = 1600;

    // The document runs in this same window and may replace any global or prototype after this file. What the port is
    // reached through is taken now, so no later replacement is ever handed the port.
    var apply = Reflect.apply;
    var postOnPort = MessagePort.prototype.postMessage;
    var dataGetter = Object.getOwnPropertyDescriptor(MessageEvent.prototype, 'data').get;
    var hasOwn = Object.prototype.hasOwnProperty;

    // What the report's actions make files with; a refresh calls nothing else.
    var FILE_TOOLS = ['PlanReportPptx', 'ExportReportPptx', 'ExportReportHtml'];

    var given = window.__quviReport || {};
    var title = typeof given.title === 'string' ? given.title : '';
    var datasets = Object.assign({}, given.datasets);
    var labels = Object.assign({}, given.labels);
    var embedded = Array.isArray(given.embedded) ? given.embedded.slice() : [];

    // The console puts its language in the frame's address beside the nonce, so it is known before any script runs — the
    // chart kit reads its words once, as the document's scripts load, and the host's answer to initialize comes after them. The
    // browser's own language is the answer only to an address that carries none.
    var frameParams = new URLSearchParams(String(location.hash || '').replace(/^#/, ''));
    if (!window.__qvKitWords) {
        var given = frameParams.get('lang');
        var language = String(given !== null ? given : ((navigator && navigator.language) || '')).toLowerCase();
        window.__qvKitWords = language.indexOf('ko') === 0 ? KIT_WORDS.ko : KIT_WORDS.en;
    }

    // ── the host ────────────────────────────────────────────────────────

    var channel = new MessageChannel();
    var port = channel.port1;
    var nextId = 1;
    var waiting = {};
    var context = {};
    var contextListeners = [];

    function post(message) {
        apply(postOnPort, port, [message]);
    }

    function request(method, params) {
        var id = nextId++;
        return new Promise(function (resolve, reject) {
            waiting[id] = [resolve, reject];
            post({ jsonrpc: '2.0', id: id, method: method, params: params });
        });
    }

    port.onmessage = function (event) {
        var m = apply(dataGetter, event, []);
        if (!m || typeof m !== 'object') return;
        if (m.method === undefined && m.id !== undefined && hasOwn.call(waiting, m.id)) {
            var settle = waiting[m.id];
            delete waiting[m.id];
            if (m.error) settle[1](new Error(m.error.message || 'the host did not call it'));
            else settle[0](m.result);
        } else if (m.method === 'ui/resource-teardown' && m.id !== undefined) {
            post({ jsonrpc: '2.0', id: m.id, result: {} });
        } else if (m.method === 'ui/notifications/host-context-changed' && m.params) {
            Object.assign(context, m.params);
            contextListeners.forEach(function (fn) {
                try {
                    fn(Object.assign({}, context));
                } catch (err) {
                    setTimeout(function () { throw err; });
                }
            });
        }
    };

    // The key that calls the voice does not leave this frame by itself. That key alone is told of, and stopped here.
    var voiceCode = '';

    function tellVoiceKey(params) {
        post({ jsonrpc: '2.0', method: 'quvi/notifications/voice-key', params: params });
    }

    function onKey(event) {
        if (!event.isTrusted) return;
        if (event.type === 'keyup') {
            if (!voiceCode || event.code !== voiceCode) return;
            voiceCode = '';
            event.preventDefault();
            tellVoiceKey({ down: false });
            return;
        }
        var keys = (event.ctrlKey ? 'Ctrl+' : '') + (event.altKey ? 'Alt+' : '') + (event.shiftKey ? 'Shift+' : '') + (event.metaKey ? 'Meta+' : '')
            + String(event.code).replace(/^(Key|Digit)/, '');
        if (!context.voiceKey || keys !== context.voiceKey) return;
        event.preventDefault();
        event.stopPropagation();
        if (event.repeat || voiceCode) return;
        voiceCode = event.code;
        tellVoiceKey({ down: true });
    }

    // The key's end is told where the keyboard went, and never here.
    function onLeft(event) {
        if (!event.isTrusted || !voiceCode) return;
        voiceCode = '';
        tellVoiceKey({ down: false, left: true });
    }

    window.addEventListener('keydown', onKey, true);
    window.addEventListener('keyup', onKey, true);
    window.addEventListener('blur', onLeft);

    // The report screen gave the document the height of its panel and the document scrolled inside it; a frame here is as
    // tall as the app asks, so it asks for the screen's room.
    function frameHeight() {
        var room = (window.screen && window.screen.availHeight) || 0;
        return Math.min(MAX_HEIGHT_PX, Math.max(MIN_HEIGHT_PX, room - CONSOLE_CHROME_PX));
    }

    // A host that is there answers at once. One that never does fails every read with this reason, instead of a page that loads
    // for ever.
    var HOST_ANSWER_MS = 15000;

    function answeredInTime(asked) {
        return new Promise(function (resolve, reject) {
            var timer = setTimeout(function () {
                reject(new Error('the console did not answer this app, so it cannot read its data — open the app again'));
            }, HOST_ANSWER_MS);
            asked.then(resolve, reject).then(function () { clearTimeout(timer); });
        });
    }

    var ready;
    try {
        parent.postMessage({ type: 'qp-port', nonce: frameParams.get('nonce') }, frameParams.get('host'), [channel.port2]);
        ready = answeredInTime(request('ui/initialize', { protocolVersion: '2026-01-26', appInfo: { name: 'report', version: '1' } }))
            .then(function (result) {
                Object.assign(context, result && result.hostContext);
                post({ jsonrpc: '2.0', method: 'ui/notifications/initialized' });
                post({ jsonrpc: '2.0', method: 'ui/notifications/size-changed', params: { height: frameHeight() } });
            });
        // A page that reads nothing has nobody to tell.
        ready.catch(function () { });
    } catch (e) {
        // Opened outside the console: there is no host to ask, as a report document had no parent outside its screen.
        ready = Promise.reject(new Error('this report reads its data only inside the console'));
        ready.catch(function () { });
    }

    // A read goes through ReadDataEndpoint and a write through CallDataEndpoint: the host asks the person before a tool that may
    // change data, and only the write is that.
    function callEndpoint(name, args) {
        return ready.then(function () {
            return request('tools/call', { name: name, arguments: args });
        });
    }

    // → {failed, data, text}: the tool's result as the host relayed it. The data surface puts its answer in the text.
    function readResult(result) {
        var text = ((result && result.content) || []).map(function (c) { return c && c.text; })
            .filter(Boolean).join('\n');
        var data = result && result.structuredContent != null ? result.structuredContent : parseJson(text);
        return { failed: !result || result.isError === true, data: data, text: text };
    }

    function parseJson(text) {
        try {
            return JSON.parse(text);
        } catch (e) {
            return null;
        }
    }

    // A refusal's own sentence: the message of an error envelope, else the text as it came.
    function reasonOf(text, fallback) {
        var body = parseJson(text);
        if (body && typeof body === 'object') {
            var message = body.message || (body.error && body.error.message) || (typeof body.error === 'string' ? body.error : '');
            if (message) return String(message);
        }
        return text || fallback;
    }

    // ── values ──────────────────────────────────────────────────────────

    // names → texts; numbers become texts. {} when none, null when not of that shape.
    function screenValues(raw) {
        if (raw === undefined || raw === null) return {};
        if (typeof raw !== 'object' || Array.isArray(raw)) return null;
        var names = Object.keys(raw);
        if (names.length > MAX_VALUES) return null;
        var out = {};
        for (var i = 0; i < names.length; i++) {
            var v = raw[names[i]];
            if (typeof v === 'string') out[names[i]] = v;
            else if (typeof v === 'number' && isFinite(v)) out[names[i]] = String(v);
            else return null;
        }
        return out;
    }

    function queryValues(query) {
        var out = {};
        query.split('&').forEach(function (pair) {
            if (!pair) return;
            var at = pair.indexOf('=');
            var dec = function (t) { return decodeURIComponent(t.replace(/\+/g, ' ')); };
            out[dec(at < 0 ? pair : pair.slice(0, at))] = at < 0 ? '' : dec(pair.slice(at + 1));
        });
        return out;
    }

    // ── a dataset read ──────────────────────────────────────────────────

    function failure(status, message) {
        return { status: status, body: { error: message } };
    }

    // Reads not yet answered, and the last body each dataset was answered with — what the screen has received, which the HTML
    // file carries (CR-C35). A read that failed leaves the body before it.
    var reading = 0;
    var received = {};

    /** → {status, body}: never rejects. The body is the one the report screen answered with. */
    function readDataset(idx, params) {
        reading++;
        return answerRead(idx, params).then(function (answer) {
            reading--;
            if (answer.status === 200) received[String(idx)] = answer.body;
            return answer;
        });
    }

    function answerRead(idx, params) {
        var key = 'dataset_' + idx;
        var values = screenValues(params);
        if (values === null) return Promise.resolve(failure(400, 'params must be an object of names to texts or numbers'));
        var endpointId = hasOwn.call(datasets, key) ? datasets[key] : null;
        if (typeof endpointId !== 'string' || !endpointId) {
            return Promise.resolve(failure(404, key + ' is not a dataset this app reads'));
        }
        var base = { endpointId: endpointId, limit: MAX_ROWS };
        // The screen read the stored rows unless values were given; the owner's kept result is that here. The server runs
        // it afresh for anyone else, so asking is safe for every viewer.
        if (Object.keys(values).length) base.params = values;
        else base.snapshot = 'read';
        return readWhole(key, base).then(function (result) {
            if (result.failure) return result.failure;
            var shown = hasOwn.call(labels, key) && labels[key] ? labels[key] : {};
            return {
                status: 200,
                body: {
                    data: result.rows,
                    meta: datasetMeta(result.rows, result.columns, context.tz),
                    label: shown.label || null,
                    columnMetadata: shown.columnMetadata || null
                }
            };
        }, function (e) {
            return failure(500, (e && e.message) || String(e));
        });
    }

    // One window of the result: its answer, or the failure to answer the read with.
    function readWindow(base, offset) {
        return callEndpoint('ReadDataEndpoint', Object.assign({ offset: offset }, base)).then(function (result) {
            var read = readResult(result);
            if (read.failed) return { failure: failure(500, reasonOf(read.text, 'ReadDataEndpoint failed')) };
            var payload = read.data;
            if (!payload || !Array.isArray(payload.rows)) return { failure: failure(500, 'empty response body') };
            return { payload: payload };
        });
    }

    // → {rows, columns} of every row of the dataset, or {failure}. The screen read every page of a dataset, so the windows
    // are joined here — only while each carries the first one's resultId and rowCount (the data did not move between them),
    // and only up to MAX_READ_ROWS. A result the app cannot return whole is an error, never the rows it did get: part of the
    // rows would draw a total that is silently short.
    function readWhole(key, base) {
        function attempt(tried) {
            return readWindow(base, 0).then(function (first) {
                if (first.failure) return first;
                var head = first.payload;
                if (head.rowCount > MAX_READ_ROWS) {
                    return { failure: failure(413, key + ' has ' + head.rowCount + ' rows, more than the ' + MAX_READ_ROWS
                        + ' an app reads, so none are shown') };
                }
                var columns = Array.isArray(head.columns) ? head.columns : [];
                var rows = head.rows.slice();
                if (!head.truncated) return { rows: rows, columns: columns };
                if (typeof head.resultId !== 'string') {
                    return { failure: failure(500, 'the server does not read ' + key + ' in windows, so its ' + head.rowCount
                        + ' rows cannot be shown') };
                }
                function more() {
                    return readWindow(base, rows.length).then(function (next) {
                        if (next.failure) return next;
                        var again = next.payload;
                        if (again.resultId !== head.resultId || again.rowCount !== head.rowCount || !again.rows.length) {
                            return { moved: true };
                        }
                        for (var i = 0; i < again.rows.length; i++) rows.push(again.rows[i]);
                        if (rows.length > head.rowCount) return { moved: true };
                        return again.truncated ? more() : { rows: rows };
                    });
                }
                return more().then(function (done) {
                    if (done.failure) return done;
                    if (!done.moved && done.rows.length === head.rowCount) return { rows: done.rows, columns: columns };
                    if (tried < READ_TRIES) return attempt(tried + 1);
                    return { failure: failure(409, key + ' changed while it was being read, or its rows do not come in one '
                        + 'order — a query that lists rows needs an ORDER BY, so none are shown') };
                });
            });
        }
        return attempt(1);
    }

    function numberOf(v) {
        if (typeof v === 'number') return v;
        if (typeof v !== 'string') return null;
        var s = v.trim();
        if (!PLAIN_DECIMAL.test(s)) return null;
        var n = Number(s);
        return isFinite(n) ? n : null;
    }

    function today(tz) {
        var parts;
        try {
            parts = new Intl.DateTimeFormat('en-US', { timeZone: tz || undefined, year: 'numeric', month: '2-digit',
                day: '2-digit' }).formatToParts(new Date());
        } catch (e) {
            parts = new Intl.DateTimeFormat('en-US', { year: 'numeric', month: '2-digit', day: '2-digit' })
                .formatToParts(new Date());
        }
        var part = function (type) { return parts.filter(function (p) { return p.type === type; })[0].value; };
        return part('year') + '-' + part('month') + '-' + part('day');
    }

    // The report screen's meta over the rows: which columns are numbers, and their sum, average, most and least. A row
    // holds a second column of the same name under name_2 — its key here — and, as on the screen, the total is the last's.
    function datasetMeta(rows, columns, tz) {
        var meta = { row_count: rows.length, generated_date: today(tz), columns: [], agg: {} };
        var seen = {};
        var keys = columns.map(function (col) {
            var key = col.name;
            for (var n = 2; hasOwn.call(seen, key); n++) key = col.name + '_' + n;
            seen[key] = true;
            return key;
        });
        var stats = columns.map(function () { return { any: false, text: false, sum: 0, count: 0, max: -Infinity, min: Infinity }; });
        rows.forEach(function (row) {
            for (var c = 0; c < columns.length; c++) {
                var v = row ? row[keys[c]] : null;
                if (v == null) continue;
                var s = stats[c];
                s.any = true;
                var n = numberOf(v);
                if (n === null) {
                    s.text = true;
                    continue;
                }
                s.sum += n;
                s.count += 1;
                if (n > s.max) s.max = n;
                if (n < s.min) s.min = n;
            }
        });
        var last = {};
        columns.forEach(function (col, c) { last[col.name] = c; });
        columns.forEach(function (col, c) {
            var numeric = rows.length === 0 ? NUMERIC_COLUMN_TYPES.indexOf(col.type) >= 0 : stats[c].any && !stats[c].text;
            meta.columns.push({ name: col.name, type: numeric ? 'number' : 'text' });
            if (!numeric || last[col.name] !== c) return;
            var s = stats[c];
            var any = s.count > 0;
            meta.agg[col.name] = { sum: s.sum, avg: any ? s.sum / s.count : 0, max: any ? s.max : 0, min: any ? s.min : 0 };
        });
        return meta;
    }

    // ── a write the document embeds ─────────────────────────────────────

    // A courtesy, not a boundary: the document's own code runs in this window and can post to the host itself. What holds an app
    // to the Data Endpoints it embeds is the host, which refuses any id the manifest does not list; this only answers a
    // wrong id early, in the words the document's own error handling already reads.
    function judgeWrite(message) {
        var endpointId = message && typeof message.endpointId === 'string' ? message.endpointId : '';
        if (!endpointId || embedded.indexOf(endpointId) < 0) {
            return { error: 'this report does not embed Data Endpoint ' + (endpointId || '(none)') + ', so it cannot call it' };
        }
        var params = screenValues(message.params);
        if (params === null) return { error: 'params must be an object of names to texts or numbers' };
        return { endpointId: endpointId, params: params };
    }

    function write(message, reply) {
        var judged = judgeWrite(message);
        if (judged.error) return reply(false, null, judged.error);
        callEndpoint('CallDataEndpoint', { endpointId: judged.endpointId, params: judged.params }).then(function (result) {
            var read = readResult(result);
            // A write the server rolled back is still its outcome — applied false and the reason — as the screen handed it on.
            if (read.data && typeof read.data === 'object' && typeof read.data.applied === 'boolean') {
                return reply(true, read.data, null);
            }
            if (read.failed) return reply(false, null, reasonOf(read.text, 'not run'));
            reply(false, null, 'Data Endpoint ' + judged.endpointId + ' does not change data, so quvi.write cannot call it');
        }, function (e) {
            reply(false, null, (e && e.message) || String(e));
        });
    }

    // ── what the document calls ─────────────────────────────────────────

    // Answers go to the document's listeners once the page is parsed — a listener a later script adds still hears them.
    var listeners = [];
    var held = [];
    var open = false;

    function deliver(d) {
        for (var i = 0; i < listeners.length; i++) {
            try {
                listeners[i](d);
            } catch (err) {
                setTimeout(function () { throw err; });
            }
        }
    }

    function emit(d) {
        if (open) deliver(d);
        else held.push(d);
    }

    function flush() {
        open = true;
        var b = held;
        held = [];
        b.forEach(deliver);
    }

    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', flush);
    else flush();

    window.__qvBridge = {
        send: function (m) {
            if (!m || typeof m !== 'object') return;
            if (m.type === 'report-fetch-dataset') {
                if (!m.requestId || typeof m.idx !== 'number') return;
                readDataset(m.idx, m.params).then(function (answer) {
                    emit({ type: 'report-fetch-dataset-response', requestId: m.requestId, body: answer.body,
                        status: answer.status });
                });
            } else if (m.type === 'report-call-write') {
                var requestId = typeof m.requestId === 'string' ? m.requestId : '';
                if (!requestId) return;
                write(m, function (ok, body, error) {
                    emit({ type: 'report-call-write-response', requestId: requestId, ok: ok, body: body || null,
                        error: error || null });
                });
            }
        },
        on: function (fn) {
            if (typeof fn === 'function') listeners.push(fn);
        }
    };

    // ── the report's actions ────────────────────────────────────────────

    function refreshEndpoint(endpointId) {
        var mapped = Object.keys(datasets).some(function (key) { return datasets[key] === endpointId; });
        if (!mapped) return Promise.reject(new Error(endpointId + ' is not a dataset this app reads'));
        // A read of the person's own rows, so ReadDataEndpoint — which refuses an endpoint that writes: the rows themselves come
        // back when the document reads again, so one row is enough to hear the outcome.
        return callEndpoint('ReadDataEndpoint', { endpointId: endpointId, limit: 1, snapshot: 'refresh' }).then(readResult);
    }

    function callFileTool(name, args) {
        if (FILE_TOOLS.indexOf(name) < 0) return Promise.reject(new Error(name + ' is not a tool the report\'s actions call'));
        return ready.then(function () {
            return request('tools/call', { name: name, arguments: args });
        }).then(readResult);
    }

    var actions = {
        ready: ready,
        title: title,
        endpoints: function () {
            var seen = [];
            Object.keys(datasets).forEach(function (key) {
                var id = datasets[key];
                if (typeof id === 'string' && id && seen.indexOf(id) < 0) seen.push(id);
            });
            return seen;
        },
        labelOf: function (endpointId) {
            var key = Object.keys(datasets).filter(function (k) { return datasets[k] === endpointId; })[0];
            return (key && hasOwn.call(labels, key) && labels[key] && labels[key].label) || key || endpointId;
        },
        refresh: refreshEndpoint,
        callFileTool: callFileTool,
        download: function (params) {
            return ready.then(function () { return request('ui/download-file', params); });
        },
        openLink: function (url) {
            return ready.then(function () { return request('ui/open-link', { url: url }); });
        },
        reload: function () {
            return ready.then(function () { return request('quvi/reload', {}); });
        },
        loading: function () { return reading > 0; },
        received: function () { return Object.assign({}, received); },
        context: function () { return Object.assign({}, context); },
        onContext: function (fn) {
            if (typeof fn === 'function') contextListeners.push(fn);
        }
    };

    // Handed once, to report-actions.js, which the page loads right after this file — before any script the report's
    // author wrote could take it.
    Object.defineProperty(window, '__qvReportActions', {
        configurable: true,
        value: function () {
            delete window.__qvReportActions;
            return actions;
        }
    });

    window.fetch = function (input) {
        var url = typeof input === 'string' ? input : (input && input.url);
        var m = url && url.match(DATASET_ADDRESS);
        if (!m) return Promise.reject(new TypeError('Network request blocked: ' + url));
        var params = null;
        if (m[2]) {
            try {
                params = queryValues(m[2]);
            } catch (e) {
                return Promise.reject(new TypeError('Malformed query: ' + url));
            }
        }
        return readDataset(parseInt(m[1], 10), params).then(function (answer) {
            return new Response(JSON.stringify(answer.body), { status: answer.status,
                headers: { 'Content-Type': 'application/json' } });
        });
    };
})();
