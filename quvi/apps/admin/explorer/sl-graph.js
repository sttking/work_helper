/**
 * Semantic Layer 의 참조 그래프 — 화면이 읽는 모양으로 접은 색인과, 그것을 그리는 데 드는 계산. DOM 을 만지지 않는다.
 *
 * 간선은 셋이다: Expression·Join → Element/Model(SQL 분석기가 푼 참조, 서버의 reference-graph), 설명·주석 속
 * [[인용]], Semantic Context 본문의 [[인용]](서버가 풀어 `citations` 로 준다 — 이름으로 온다). 설명·주석의 [[이름]] 은
 * Semantic Context 의 Skill 을 가리킬 수도 있다(Memory 는 인용이 가리키지 못한다). 서버 그래프가 없으면(읽기 화면) 앞의
 * 것이 비고 나머지는 그대로 선다.
 */

function lower(s) { return s == null ? '' : String(s).toLowerCase(); }
function idOf(o, key) { return o == null ? null : (o[key] != null ? o[key] : o.id); }
var EMPTY_REFS = { columnIds: [], tableIds: [], unchecked: [] };

export function buildSlIndex(input) {
    var models = (input.models || []).slice().sort(function (a, b) { return lower(a.name).localeCompare(lower(b.name)); });
    var expressions = (input.expressions || []).slice().sort(function (a, b) { return lower(a.name).localeCompare(lower(b.name)); });
    var joins = (input.joins || []).slice().sort(function (a, b) { return lower(a.name).localeCompare(lower(b.name)); });
    var graph = input.graph || null;
    var contexts = input.contexts || [];

    var modelById = {}, modelByName = {};
    models.forEach(function (m) {
        modelById[idOf(m, 'tableId')] = m;
        modelByName[lower(m.name)] = m;
    });
    var exprById = {}, exprByName = {};
    expressions.forEach(function (x) { exprById[idOf(x, 'expressionId')] = x; exprByName[lower(x.name)] = x; });
    var joinById = {}, joinByName = {};
    joins.forEach(function (j) { joinById[idOf(j, 'joinId')] = j; joinByName[lower(j.name)] = j; });
    // 인용의 풀이는 서버(Semantic Context 읽기의 citations)와 같아야 한다 — 탭과 노드 페이지가 한 인용을 달리 판정하지
    // 않게. 그래서 이름(Expression·Join·Skill)은 대소문자까지 같아야 가리키고, 테이블 자리는 SQL 식별자처럼 가리지 않는다.
    // 물리 table 이름은 그 이름을 든 Semantic Table 이 하나일 때만 선다. 키가 이름 그대로라 prototype 없는 객체에 둔다.
    var exprByCite = Object.create(null), joinByCite = Object.create(null), modelByCite = Object.create(null);
    expressions.forEach(function (x) { if (x.name && !(x.name in exprByCite)) exprByCite[x.name] = x; });
    joins.forEach(function (j) { if (j.name && !(j.name in joinByCite)) joinByCite[j.name] = j; });
    var physicalCount = {};
    models.forEach(function (m) { if (m.tableName) physicalCount[lower(m.tableName)] = (physicalCount[lower(m.tableName)] || 0) + 1; });
    models.forEach(function (m) { if (m.name && !(lower(m.name) in modelByCite)) modelByCite[lower(m.name)] = m; });
    models.forEach(function (m) {
        if (m.tableName && physicalCount[lower(m.tableName)] === 1 && !(lower(m.tableName) in modelByCite)) modelByCite[lower(m.tableName)] = m;
    });
    // 인용이 가리킬 수 있는 것은 Skill 뿐이다 — Memory 의 이름은 prompt 에 닿지 않아 agent 가 그것으로 할 일이 없다.
    var contextByName = Object.create(null);
    contexts.forEach(function (c) {
        var title = String(c.title || '').trim();
        if (c.kind === 'SKILL' && title && !(title in contextByName)) contextByName[title] = c;
    });

    function refs(kind, id) {
        if (!graph) return EMPTY_REFS;
        var map = kind === 'join' ? graph.joins : graph.expressions;
        return (map && map[id]) || EMPTY_REFS;
    }

    var elementUsers = {}, modelUsers = {};
    function addUsers(kind, item, id) {
        var r = refs(kind, id);
        r.columnIds.forEach(function (eid) { (elementUsers[eid] = elementUsers[eid] || []).push({ kind: kind, item: item }); });
        r.tableIds.forEach(function (mid) { (modelUsers[mid] = modelUsers[mid] || []).push({ kind: kind, item: item }); });
    }
    expressions.forEach(function (x) { addUsers('expression', x, idOf(x, 'expressionId')); });
    joins.forEach(function (j) { addUsers('join', j, idOf(j, 'joinId')); });

    var index = {
        hasGraph: !!graph,
        models: models,
        expressions: expressions,
        joins: joins,
        model: function (id) { return modelById[id] || null; },
        modelNamed: function (name) { return modelByName[lower(name)] || null; },
        expression: function (id) { return exprById[id] || null; },
        expressionNamed: function (name) { return exprByName[lower(name)] || null; },
        join: function (id) { return joinById[id] || null; },
        joinNamed: function (name) { return joinByName[lower(name)] || null; },
        refs: function (kind, item) { return refs(kind, idOf(item, kind === 'join' ? 'joinId' : 'expressionId')); },
        /** Expression·Join 이 참조하는 Model — SQL 분석이 푼 것. */
        modelsOf: function (kind, item) {
            return this.refs(kind, item).tableIds.map(function (id) { return modelById[id]; }).filter(Boolean);
        },
        joinsOfModel: function (model) {
            var mid = idOf(model, 'tableId');
            return joins.filter(function (j) { return refs('join', idOf(j, 'joinId')).tableIds.indexOf(mid) >= 0; });
        },
        /** Join 으로 1-hop 인 Model 과 그 Join. Join 이 셋 이상의 Model 을 잇으면 그 전부가 서로 이웃이다. */
        joinNeighbors: function (model) {
            var mid = idOf(model, 'tableId'), out = [];
            this.joinsOfModel(model).forEach(function (j) {
                refs('join', idOf(j, 'joinId')).tableIds.forEach(function (other) {
                    if (other !== mid && modelById[other]) out.push({ model: modelById[other], join: j });
                });
            });
            return out;
        },
        usersOfElement: function (element) { return elementUsers[idOf(element, 'columnId')] || []; },
        usersOfModel: function (model) { return modelUsers[idOf(model, 'tableId')] || []; },
        counts: function (element) {
            var c = graph && graph.columns ? graph.columns[idOf(element, 'columnId')] : null;
            return { exprCount: c ? c.exprCount || 0 : 0, testCount: c ? c.testCount || 0 : 0 };
        },
        /**
         * 이 노드를 [[인용]] 한 Expression·Join(주석)과 Semantic Table(설명) — `test(resolved)` 가 인용 하나를 `resolveCitation` 으로
         * 푼 것이 이 노드인지 답한다. Semantic Column 설명은 그 Semantic Table 을 연 때만 읽힌다.
         */
        citedBy: function (test) {
            var self = this, out = [];
            function cites(names) { return names.some(function (n) { var r = self.resolveCitation(n); return r && test(r); }); }
            expressions.forEach(function (x) { if (cites(citedNames(x.expr, true))) out.push({ kind: 'expression', item: x }); });
            joins.forEach(function (j) { if (cites(citedNames(j.expr, true))) out.push({ kind: 'join', item: j }); });
            models.forEach(function (m) { if (cites(citedNames(m.description, false))) out.push({ kind: 'table', item: m }); });
            return out;
        },
        contexts: contexts,
        contextNamed: function (name) { return contextByName[String(name || '').trim()] || null; },
        /**
         * 이 노드를 본문에서 인용한 Semantic Context 항목 — `test(resolved)` 가 인용 하나를 이 화면의 색인으로 푼 것을 받아 그
         * 노드인지 답한다. 판정(LIVE·HIDDEN·MISSING)은 서버의 것을 그대로 싣는다.
         */
        contextsCiting: function (test) {
            var self = this, out = [];
            contexts.forEach(function (c) {
                var hit = (c.citations || []).filter(function (ct) {
                    var r = self.resolveCitation(ct.name);
                    return r && test(r);
                })[0];
                if (hit) out.push({ item: c, citation: hit });
            });
            return out;
        },
        /**
         * [[이름]] 이 가리키는 것 — Expression·Join 이름, Semantic Context Skill 이름, 통째로 Semantic Table(이름·물리 table 이름),
         * 어느 '.' 에서 끊었을 때 앞이 Semantic Table 인 `table.column` 순이다. 이름이 겹치면 앞의 것이 가리킨다. Semantic Column 은
         * Semantic Table 쪽만 확인한다(Semantic Column 은 Semantic Table 을 연 때만 받는다).
         */
        resolveCitation: function (name) {
            var n = String(name || '').trim();
            if (!n) return null;
            if (n in exprByCite) return { kind: 'expression', item: exprByCite[n] };
            if (n in joinByCite) return { kind: 'join', item: joinByCite[n] };
            if (n in contextByName) return { kind: 'context', item: contextByName[n] };
            if (lower(n) in modelByCite) return { kind: 'table', item: modelByCite[lower(n)] };
            for (var dot = n.indexOf('.'); dot > 0; dot = n.indexOf('.', dot + 1)) {
                var head = lower(n.slice(0, dot).trim()), element = n.slice(dot + 1).trim();
                if (element && head in modelByCite) return { kind: 'column', model: modelByCite[head], element: element };
            }
            return null;
        }
    };
    return index;
}

/** [[이름]] 인용 — `commentsOnly` 면 SQL 의 `/* *\/` 주석 안의 것만(본문의 `[[` 는 인용이 아니다). */
export function citedNames(text, commentsOnly) {
    if (!text) return [];
    var src = String(text), out = [];
    var parts = commentsOnly ? (src.match(/\/\*[\s\S]*?\*\//g) || []) : [src];
    parts.forEach(function (part) {
        var re = /\[\[([^\[\]\r\n]+)\]\]/g, m;
        while ((m = re.exec(part))) out.push(m[1].trim());
    });
    return out;
}

/**
 * SQL 속 식별자 하나를 분석기가 푼 Element 중 하나로 잇는다. `candidates` 는 그 Expression·Join 의 참조 Element 와
 * 그 Model 이다 — 이 목록 밖으로는 잇지 않는다(이름이 같다는 것은 참조라는 증거가 아니다).
 * 한정자가 없는데 같은 column 이 둘 이상이면 잇지 않는다.
 */
export function resolveIdentifier(qualifier, column, candidates) {
    var col = lower(column);
    var hits = (candidates || []).filter(function (c) {
        return lower(c.element.column) === col || lower(c.element.name) === col;
    });
    if (qualifier) {
        var q = lower(qualifier);
        var qualified = hits.filter(function (c) { return lower(c.model.name) === q || lower(c.model.tableName) === q; });
        if (qualified.length === 1) return qualified[0];
        if (qualified.length > 1) return null;
    }
    return hits.length === 1 ? hits[0] : null;
}

/**
 * navigator 검색에 걸린 Model — 이름·라벨로 걸린 것이 먼저, Element 설명으로만 걸린 것(`weak`)이 뒤(각 무리 안은 받은 순서).
 * elementsOf 가 아직 받지 않은 Model 에 null 을 주면 그 Model 은 이름으로만 걸린다.
 */
export function searchModels(models, elementsOf, q) {
    q = lower(q);
    function hit(s) { return lower(s).indexOf(q) >= 0; }
    var named = [], described = [];
    (models || []).forEach(function (m) {
        if (!q) { named.push({ model: m, weak: false, elHits: [] }); return; }
        var byName = [], byDesc = [];
        (elementsOf(m) || []).forEach(function (e) {
            if (hit(e.name) || hit(e.column) || hit(e.label)) byName.push(e);
            else if (hit(e.description)) byDesc.push(e);
        });
        // 설명은 '금액'·'코드' 같은 흔한 낱말이 많아 거의 모든 Model 에 걸린다 — 빼지 않고 아래로 내린다.
        if (hit(m.name) || hit(m.tableName) || byName.length) named.push({ model: m, weak: false, elHits: byName.concat(byDesc) });
        else if (byDesc.length) described.push({ model: m, weak: true, elHits: byDesc });
    });
    return named.concat(described);
}

// ===== layout =====

/**
 * Semantic Table Map 의 칸 배치 — Semantic Table 을 열(column)과 줄(row)의 칸에 놓는다. 같은 입력이면 같은 그림이다.
 * 이어진 덩어리마다 Join 이 가장 많은 Semantic Table 을 가운데 열에 두고, Join 거리만큼 왼쪽·오른쪽 열로 벌린다(별 모양 schema 의
 * 사실 table 이 가운데에 서는 모양). 한 열 안의 순서는 이웃 열의 자리 평균으로 맞춰 간선이 덜 꼬이게 한다.
 * 덩어리는 큰 것부터 위에서 아래로 쌓는다. 반환: { pos: { id: { col, row } }, cols, rows } — 칸 좌표이고 픽셀은 그리는 쪽이 정한다.
 */
export function gridLayout(nodeIds, edges) {
    var adj = {};
    nodeIds.forEach(function (id) { adj[id] = []; });
    edges.forEach(function (e) {
        if (!adj[e[0]] || !adj[e[1]] || e[0] === e[1]) return;
        if (adj[e[0]].indexOf(e[1]) < 0) adj[e[0]].push(e[1]);
        if (adj[e[1]].indexOf(e[0]) < 0) adj[e[1]].push(e[0]);
    });
    var byDegree = function (a, b) { return adj[b].length - adj[a].length || String(a).localeCompare(String(b)); };
    var seen = {}, comps = [];
    nodeIds.slice().sort(byDegree).forEach(function (start) {
        if (seen[start]) return;
        var comp = [], queue = [start];
        seen[start] = true;
        while (queue.length) {
            var id = queue.shift();
            comp.push(id);
            adj[id].slice().sort(byDegree).forEach(function (n) { if (!seen[n]) { seen[n] = true; queue.push(n); } });
        }
        comps.push(comp);
    });
    comps.sort(function (a, b) { return b.length - a.length || String(a[0]).localeCompare(String(b[0])); });

    var pos = {}, rowBase = 0, maxSpan = 0;
    comps.forEach(function (comp) {
        // 가운데(0)에서 Join 거리만큼 벌린다. 첫 고리의 이웃은 왼쪽·오른쪽을 번갈아 받고, 그 너머는 부모 쪽을 따른다.
        var root = comp[0], col = {}, queue = [root], flip = 0;
        col[root] = 0;
        while (queue.length) {
            var id = queue.shift();
            adj[id].slice().sort(byDegree).forEach(function (n) {
                if (col[n] != null) return;
                var side = col[id] === 0 ? (flip++ % 2 === 0 ? 1 : -1) : (col[id] > 0 ? 1 : -1);
                col[n] = col[id] + side;
                queue.push(n);
            });
        }
        var cols = {};
        comp.forEach(function (id) { (cols[col[id]] = cols[col[id]] || []).push(id); });
        var keys = Object.keys(cols).map(Number).sort(function (a, b) { return a - b; });
        keys.forEach(function (k) { cols[k].sort(byDegree); });
        // 이웃 열 자리의 평균(barycenter)으로 몇 번 훑어 줄을 맞춘다 — 가운데에서 바깥으로.
        var rowOf = {};
        keys.forEach(function (k) { cols[k].forEach(function (id, i) { rowOf[id] = i; }); });
        for (var sweep = 0; sweep < 4; sweep++) {
            keys.forEach(function (k) {
                if (k === 0) return;
                var inner = k > 0 ? k - 1 : k + 1;
                var bary = function (id) {
                    var ns = adj[id].filter(function (n) { return col[n] === inner; });
                    return ns.length ? ns.reduce(function (t, n) { return t + rowOf[n]; }, 0) / ns.length : rowOf[id];
                };
                var b = {};
                cols[k].forEach(function (id) { b[id] = bary(id); });
                cols[k].sort(function (x, y) { return b[x] - b[y] || byDegree(x, y); });
                cols[k].forEach(function (id, i) { rowOf[id] = i; });
            });
        }
        var height = Math.max.apply(null, keys.map(function (k) { return cols[k].length; }));
        keys.forEach(function (k) {
            var offset = Math.floor((height - cols[k].length) / 2);
            cols[k].forEach(function (id, i) { pos[id] = { col: k, row: rowBase + offset + i }; });
        });
        maxSpan = Math.max(maxSpan, -keys[0], keys[keys.length - 1]);
        rowBase += height + 1;
    });
    // 열을 0 부터 세도록 민다 — 모든 덩어리가 같은 가운데 열을 쓴다.
    nodeIds.forEach(function (id) { if (pos[id]) pos[id].col += maxSpan; });
    return { pos: pos, cols: maxSpan * 2 + 1, rows: Math.max(rowBase - 1, 0) };
}

/**
 * Semantic Table Map 의 그림 좌표 — 칸 배치를 픽셀로 펴고, Join 선의 길·교차·이름표 자리와 Semantic Table 상자 안의 Expression 칩을
 * 정한다. 같은 입력이면 같은 그림이다.
 * measure(text, kind) 는 글자 폭(px)이다 — kind: 'head'(상자 머리)·'meta'(상자 몸)·'chip'(Expression)·'edge'(Join 이름표).
 * cells: { key: { col, row } } 는 사람이 옮긴 뒤의 칸 — 칸 배치를 이긴다. 거기 없는 Semantic Table 이 그 칸들과 겹치면 빈 칸으로 비킨다.
 * 반환의 route.pts 는 가로·세로 토막만으로 된 꺾은 선, route.hops 는 그 선의 가로 토막이 다른 선의 세로 토막을 넘는 x 다.
 */
export function mapGeometry(models, joins, extras, measure, cells) {
    var BASE_H = 62, PAD = 24, LANE = 10, CHIP_H = 18, CHIP_GAP = 4, CHIP_ROWS = 3, LABEL_H = 20;
    var ids = models.map(function (m) { return m.key; });
    var byKey = {};
    models.forEach(function (m) { byKey[m.key] = m; });
    var pairs = [];
    joins.forEach(function (j) {
        var ks = j.modelKeys.filter(function (k) { return byKey[k]; });
        for (var i = 0; i < ks.length; i++) for (var k = i + 1; k < ks.length; k++) if (ks[i] !== ks[k]) pairs.push({ a: ks[i], b: ks[k], join: j });
    });
    var lay = gridLayout(ids, pairs.map(function (p) { return [p.a, p.b]; }));
    var pos = {};
    ids.forEach(function (id) { pos[id] = { col: lay.pos[id].col, row: lay.pos[id].row }; });
    var taken = {}, fixed = {};
    Object.keys(cells || {}).forEach(function (k) {
        if (!pos[k] || taken[cells[k].col + ':' + cells[k].row]) return;
        pos[k] = { col: cells[k].col, row: cells[k].row };
        taken[pos[k].col + ':' + pos[k].row] = fixed[k] = true;
    });
    var cols = 0, rows = 0;
    ids.forEach(function (id) { cols = Math.max(cols, pos[id].col + 1); rows = Math.max(rows, pos[id].row + 1); });
    ids.forEach(function (id) {
        if (fixed[id]) return;
        var c = pos[id];
        for (var r = 0; taken[c.col + ':' + c.row]; r++) c = { col: r % cols, row: Math.floor(r / cols) };
        pos[id] = c;
        taken[c.col + ':' + c.row] = true;
    });
    // 아무 Model 도 서지 않은 열·행은 접는다 — 칸 배치는 가운데 열을 맞추느라 한쪽 끝 열을 비워 두기도 한다.
    var usedCol = {}, usedRow = {};
    ids.forEach(function (id) { usedCol[pos[id].col] = true; usedRow[pos[id].row] = true; });
    var colMap = {}, rowMap = {};
    Object.keys(usedCol).map(Number).sort(function (a, b) { return a - b; }).forEach(function (v, i) { colMap[v] = i; });
    Object.keys(usedRow).map(Number).sort(function (a, b) { return a - b; }).forEach(function (v, i) { rowMap[v] = i; });
    ids.forEach(function (id) { pos[id] = { col: colMap[pos[id].col], row: rowMap[pos[id].row] }; });
    cols = Object.keys(colMap).length;
    rows = Object.keys(rowMap).length;

    // 상자 폭은 하나로(열이 곧게 선다) — 실제 글자 폭으로 재고, 상한을 넘는 이름은 줄여 쓴다.
    function fit(text, kind, max) {
        text = String(text == null ? '' : text);
        if (measure(text, kind) <= max) return { text: text, cut: false };
        var lo = 0, hi = text.length;
        while (lo < hi) { var mid = (lo + hi + 1) >> 1; if (measure(text.slice(0, mid) + '…', kind) <= max) lo = mid; else hi = mid - 1; }
        return { text: text.slice(0, lo) + '…', cut: true };
    }
    var BW = Math.round(Math.min(240, Math.max(160, models.reduce(function (w, m) {
        return Math.max(w, measure(m.label, 'head') + 24, m.sub ? measure(m.sub, 'meta') + 24 : 0, m.meta ? measure(m.meta, 'meta') + 24 : 0);
    }, 0))));

    // Expression 은 처음 딛는 Model 상자 안에 칩으로 줄짓는다 — 상자 밖 위성은 이웃 위성의 이름을 덮는다. 넘치면 마지막 칩이 "+n".
    var inner = BW - 16, chipsOf = {};
    ids.forEach(function (id) { chipsOf[id] = []; });
    var mine = {};
    (extras || []).forEach(function (x) {
        var ks = x.modelKeys.filter(function (k) { return byKey[k]; });
        if (ks.length) (mine[ks[0]] = mine[ks[0]] || []).push({ x: x, others: ks.slice(1) });
    });
    Object.keys(mine).forEach(function (id) {
        var list = mine[id], rowsOut = [[]], rowW = 0, placed = 0;
        for (var i = 0; i < list.length; i++) {
            var mark = list[i].others.length ? measure('⇄' + (list[i].others.length + 1), 'chip') + 6 : 0;
            var f = fit(list[i].x.label, 'chip', inner - 22 - mark), w = Math.ceil(measure(f.text, 'chip') + 22 + mark);
            if (rowW && rowW + CHIP_GAP + w > inner) {
                if (rowsOut.length === CHIP_ROWS) break;
                rowsOut.push([]); rowW = 0;
            }
            rowsOut[rowsOut.length - 1].push({ key: list[i].x.key, label: list[i].x.label, text: f.text, cut: f.cut, others: list[i].others,
                w: w, dx: rowW ? rowW + CHIP_GAP : 0, line: rowsOut.length - 1 });
            rowW += (rowW ? CHIP_GAP : 0) + w;
            placed++;
        }
        if (placed < list.length) {
            var last = rowsOut[rowsOut.length - 1], drop = last.pop();
            last.push({ more: list.slice(placed - 1).map(function (o) { return o.x.label; }), w: 40, dx: drop.dx, line: drop.line });
        }
        chipsOf[id] = [].concat.apply([], rowsOut);
        chipsOf[id].lines = rowsOut.length;
    });
    function boxH(id) { return BASE_H + (chipsOf[id].lines ? chipsOf[id].lines * (CHIP_H + CHIP_GAP) + 8 : 0); }

    // 선의 길 — 같은 열이면 오른쪽 틈으로 나갔다 들어오고, 이웃 열이면 그 사이 틈에서 꺾고, 열을 건너뛰면 행 사이 통로로
    // 돈다(상자를 가로지르지 않는다). 한 틈·한 통로 안의 선은 저마다 차선을 받아 포개지지 않는다.
    var gaps = [], cors = {};
    for (var g = 0; g < cols; g++) gaps.push([]);
    for (var c = -1; c < rows; c++) cors[c] = [];
    var routes = pairs.map(function (p) {
        var a = pos[p.a], b = pos[p.b], ka = p.a, kb = p.b;
        if (a.col > b.col || (a.col === b.col && a.row > b.row)) { var t = a; a = b; b = t; ka = p.b; kb = p.a; }
        var r = { a: ka, b: kb, join: p.join, ca: a, cb: b };
        if (a.col === b.col) r.type = 'same';
        else if (b.col === a.col + 1) r.type = 'adj';
        else { r.type = 'skip'; r.cor = Math.min(a.row, b.row); cors[r.cor].push(r); }
        gaps[a.col].push({ r: r, seg: 1 });
        if (r.type === 'skip') gaps[b.col - 1].push({ r: r, seg: 2 });
        return r;
    });
    gaps.forEach(function (ls) {
        ls.sort(function (p, q) {
            return ((p.r.type === 'same') - (q.r.type === 'same')) || ((p.r.ca.row + p.r.cb.row) - (q.r.ca.row + q.r.cb.row))
                || (p.r.cb.row - q.r.cb.row) || String(p.r.join.key).localeCompare(String(q.r.join.key));
        });
    });
    // 열 사이 틈은 Join 이름표 하나가 들어갈 만큼은 된다 — 좁으면 이름표 놓을 자리가 상자뿐이라 서로 포개진다.
    var labelW = Math.min(140, joins.reduce(function (w, j) { return Math.max(w, Math.ceil(measure(j.label, 'edge')) + 14); }, 0));
    var gapW = gaps.map(function (ls, i) {
        return i === cols - 1 ? (ls.length ? ls.length * LANE + 30 : 0) : Math.max(64, ls.length * LANE + 44, labelW + 28);
    });
    var corH = {};
    for (c = -1; c < rows; c++) corH[c] = cors[c].length ? Math.max(38, cors[c].length * LANE + 28) : (c === -1 || c === rows - 1 ? 0 : 30);
    var colLeft = [], x = PAD;
    for (c = 0; c < cols; c++) { colLeft[c] = x; x += BW + gapW[c]; }
    var W = x + PAD;
    var rowH = [];
    for (c = 0; c < rows; c++) rowH[c] = BASE_H;
    ids.forEach(function (id) { rowH[pos[id].row] = Math.max(rowH[pos[id].row], boxH(id)); });
    var rowTop = [], y = PAD + corH[-1];
    for (c = 0; c < rows; c++) { rowTop[c] = y; y += rowH[c] + corH[c]; }
    var H = y + PAD;
    var boxes = {};
    models.forEach(function (m) {
        var L = fit(m.label, 'head', BW - 22);
        boxes[m.key] = { key: m.key, x: colLeft[pos[m.key].col], y: rowTop[pos[m.key].row], w: BW, h: boxH(m.key), col: pos[m.key].col, row: pos[m.key].row,
            label: L.text, labelCut: L.cut, sub: m.sub ? fit(m.sub, 'meta', BW - 22).text : '', meta: m.meta || '', chips: chipsOf[m.key] };
    });
    gaps.forEach(function (ls, gi) {
        var mid = colLeft[gi] + BW + (gi === cols - 1 ? 14 + (ls.length - 1) * LANE / 2 : gapW[gi] / 2);
        ls.forEach(function (l, i) { l.r[l.seg === 1 ? 'x1' : 'x2'] = mid + (i - (ls.length - 1) / 2) * LANE; });
    });
    Object.keys(cors).forEach(function (k) {
        var ki = Number(k), ls = cors[ki], mid = (ki === -1 ? PAD : rowTop[ki] + rowH[ki]) + corH[ki] / 2;
        ls.sort(function (p, q) { return p.ca.col - q.ca.col || p.cb.col - q.cb.col || String(p.join.key).localeCompare(String(q.join.key)); });
        ls.forEach(function (r, i) { r.cy = mid + (i - (ls.length - 1) / 2) * LANE; });
    });

    // 포트 — 한 옆구리에 닿는 선을 상대쪽 높이 순으로 나눠 꽂는다. 한 점에서 모두 나가면 첫 토막이 포개진다.
    var ports = {};
    function addPort(key, side, r, end, toward) { (ports[key + '\u0000' + side] = ports[key + '\u0000' + side] || []).push({ r: r, end: end, toward: toward }); }
    routes.forEach(function (r) {
        var A = boxes[r.a], B = boxes[r.b];
        addPort(r.a, 'R', r, 'pa', r.type === 'skip' ? r.cy : B.y + BASE_H / 2);
        addPort(r.b, r.type === 'same' ? 'R' : 'L', r, 'pb', r.type === 'skip' ? r.cy : A.y + BASE_H / 2);
    });
    Object.keys(ports).forEach(function (pk) {
        var ps = ports[pk], bx = boxes[pk.split('\u0000')[0]], n = ps.length, y0 = bx.y + 12, y1 = bx.y + bx.h - 10;
        ps.sort(function (p, q) { return p.toward - q.toward || String(p.r.join.key).localeCompare(String(q.r.join.key)); });
        ps.forEach(function (p, i) { p.r[p.end] = n === 1 ? bx.y + BASE_H / 2 : y0 + i * (y1 - y0) / (n - 1); });
    });
    function trace(r) {
        var A = boxes[r.a], B = boxes[r.b], ax = A.x + A.w, pts;
        if (r.type === 'same') pts = [[ax, r.pa], [r.x1, r.pa], [r.x1, r.pb], [B.x + B.w, r.pb]];
        else if (r.type === 'adj') pts = [[ax, r.pa], [r.x1, r.pa], [r.x1, r.pb], [B.x, r.pb]];
        else pts = [[ax, r.pa], [r.x1, r.pa], [r.x1, r.cy], [r.x2, r.cy], [r.x2, r.pb], [B.x, r.pb]];
        r.pts = pts.map(function (p) { return [Math.round(p[0]), Math.round(p[1])]; });
        r.hops = [];
    }
    routes.forEach(trace);
    // 한 틈의 양쪽 상자에서 나가는 토막과 들어오는 토막이 같은 높이면 차선 사이에서 포개진다 — 들어오는 쪽 포트를 비킨다.
    function stubClash(r) {
        var last = r.pts.length - 1, y = r.pts[last][1], x0 = Math.min(r.pts[last - 1][0], r.pts[last][0]), x1 = Math.max(r.pts[last - 1][0], r.pts[last][0]);
        return routes.some(function (o) {
            if (o === r) return false;
            for (var i = 0; i < o.pts.length - 1; i++) {
                var p = o.pts[i], q = o.pts[i + 1];
                if (p[1] === y && q[1] === y && Math.min(x1, Math.max(p[0], q[0])) - Math.max(x0, Math.min(p[0], q[0])) > 0) return true;
            }
            return false;
        });
    }
    routes.forEach(function (r) {
        var B = boxes[r.b], base = r.pb;
        for (var k = 1; k <= 6 && stubClash(r); k++) {
            var y = base + (k % 2 ? 1 : -1) * Math.ceil(k / 2) * 6;
            if (y < B.y + 8 || y > B.y + B.h - 6) continue;
            r.pb = y;
            trace(r);
        }
    });

    // 교차 — 가로 토막이 다른 선의 세로 토막을 넘는 자리. 그리는 쪽이 그 자리에서 가로 선을 넘겨(⌒) 이어지지 않았음을 보인다.
    var HOP = 5, segs = [];
    routes.forEach(function (r, ri) { for (var i = 0; i < r.pts.length - 1; i++) segs.push({ ri: ri, i: i, p: r.pts[i], q: r.pts[i + 1] }); });
    segs.forEach(function (h) {
        if (h.p[1] !== h.q[1]) return;
        var hx0 = Math.min(h.p[0], h.q[0]), hx1 = Math.max(h.p[0], h.q[0]), hy = h.p[1];
        segs.forEach(function (v) {
            if (v.ri === h.ri || v.p[0] !== v.q[0]) return;
            var vx = v.p[0];
            if (vx > hx0 + HOP + 1 && vx < hx1 - HOP - 1 && hy > Math.min(v.p[1], v.q[1]) + 1 && hy < Math.max(v.p[1], v.q[1]) - 1) routes[h.ri].hops.push([h.i, vx]);
        });
    });

    // Join 이름표 — 선 위 후보 자리 중 상자·먼저 선 이름표와 덜 겹치고 다른 선을 덜 덮는 곳. 모두 한 번에 놓아 두므로
    // 상자에 올려 여러 개가 한꺼번에 켜져도, 모두 켜도 서로 비켜 서 있다. 자리가 적은 선부터 놓는다.
    var obstacles = models.map(function (m) { var b = boxes[m.key]; return { x: b.x - 3, y: b.y - 3, w: b.w + 6, h: b.h + 6 }; });
    function area(a, b) {
        var w = Math.min(a.x + a.w, b.x + b.w) - Math.max(a.x, b.x), h = Math.min(a.y + a.h, b.y + b.h) - Math.max(a.y, b.y);
        return w > 0 && h > 0 ? w * h : 0;
    }
    function crosses(s, rc) {
        return Math.min(s.p[0], s.q[0]) <= rc.x + rc.w && Math.max(s.p[0], s.q[0]) >= rc.x && Math.min(s.p[1], s.q[1]) <= rc.y + rc.h && Math.max(s.p[1], s.q[1]) >= rc.y;
    }
    function rectAt(r, cx, cy) { return { x: cx - r.lw / 2 - 3, y: cy - LABEL_H / 2 - 3, w: r.lw + 6, h: LABEL_H + 6 }; }
    routes.forEach(function (r) {
        r.lw = Math.ceil(measure(r.join.label, 'edge')) + 14;
        r.cands = [];
        var n = r.pts.length - 1, ts = [0.5, 0.35, 0.65, 0.2, 0.8, 0.1, 0.9], best = -1, bi = 0;
        for (var i = 0; i < n; i++) {
            var p = r.pts[i], q = r.pts[i + 1], horiz = p[1] === q[1], len = Math.abs(horiz ? q[0] - p[0] : q[1] - p[1]);
            if (len > best) { best = len; bi = i; }
            if (horiz ? len < r.lw + 8 : len < LABEL_H + 8) continue;
            var edgeSeg = i === 0 || i === n - 1 ? 6 : 0;
            ts.forEach(function (t, ti) { r.cands.push({ x: p[0] + (q[0] - p[0]) * t, y: p[1] + (q[1] - p[1]) * t, cost: ti * 2 + edgeSeg }); });
        }
        // 선 위에 자리가 없으면 가장 긴 토막의 가운데에서 비켜 서고, 그리는 쪽이 가는 선으로 잇는다.
        var mx = (r.pts[bi][0] + r.pts[bi + 1][0]) / 2, my = (r.pts[bi][1] + r.pts[bi + 1][1]) / 2;
        [[0, -18], [0, 18], [0, -32], [0, 32], [-(r.lw / 2 + 12), 0], [r.lw / 2 + 12, 0], [0, -46], [0, 46]].forEach(function (d, k) {
            r.cands.push({ x: mx + d[0], y: my + d[1], cost: 40 + k * 3, leader: [mx, my] });
        });
    });
    var placed = [];
    routes.slice().sort(function (a, b) { return a.cands.length - b.cands.length || String(a.join.key).localeCompare(String(b.join.key)); }).forEach(function (r) {
        var pick = null, pickCost = Infinity;
        r.cands.forEach(function (cd) {
            var rc = rectAt(r, cd.x, cd.y);
            if (rc.x < 0 || rc.y < 0 || rc.x + rc.w > W || rc.y + rc.h > H) return;
            var onLabels = placed.reduce(function (t, o) { return t + area(rc, o); }, 0);
            var onBoxes = obstacles.reduce(function (t, o) { return t + area(rc, o); }, 0);
            var covered = segs.filter(function (s) { return routes[s.ri] !== r && crosses(s, rc); }).length;
            var cost = cd.cost + covered * 5 + onLabels * 10 + onBoxes * 2;
            if (cost < pickCost) { pick = cd; pickCost = cost; }
        });
        pick = pick || r.cands[0];
        r.label = { x: Math.round(pick.x), y: Math.round(pick.y), w: r.lw, h: LABEL_H, leader: pick.leader || null };
        placed.push(rectAt(r, pick.x, pick.y));
    });
    routes.forEach(function (r) { delete r.cands; delete r.lw; delete r.ca; delete r.cb; });

    return { W: W, H: H, bw: BW, baseH: BASE_H, chipH: CHIP_H, chipGap: CHIP_GAP, boxes: boxes, routes: routes, hop: HOP,
        // 끌어 놓을 칸 — 오른쪽 열 하나·아래 행 하나를 더 둬 빈 칸으로도 옮길 수 있다.
        cells: { cols: cols, rows: rows, colLeft: colLeft.concat([colLeft[cols - 1] + BW + Math.max(gapW[cols - 1], 64)]),
            rowTop: rowTop.concat([rowTop[rows - 1] + rowH[rows - 1] + Math.max(corH[rows - 1], 30)]) } };
}
