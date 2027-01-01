// Purpose: invariant — Semantic Layer 화면의 참조 간선은 SQL 분석기가 푼 것만 잇는다. 이름이 같다는 것만으로 SQL 속
// 식별자를 Element 로 잇지 않고, 주석 밖의 [[ ]] 는 인용이 아니다. 인용 하나는 한 대상을 가리키고, Expression·Join 이름,
// Semantic Context Skill 이름, table, table 과 column 순으로 찾는다. 이름 인용은 대소문자까지 같을 때만 가리킨다 — 서버가 푼
// citations 와 노드 페이지가 한 인용을 달리 판정하지 않는다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { buildSlIndex, citedNames, resolveIdentifier, gridLayout, mapGeometry }
    from '../admin/explorer/sl-graph.js';

const models = [
    { tableId: 1, name: 'orders', tableName: 'ORDERS' },
    { tableId: 2, name: 'store', tableName: 'STORE' },
    { tableId: 3, name: 'customer', tableName: 'CUSTOMER' },
    { tableId: 4, name: 'product', tableName: 'PRODUCT' }
];
const joins = [{ joinId: 10, name: 'orders_store', expr: 'x' }, { joinId: 11, name: 'orders_customer', expr: '/* [[orders]] */ y' }];
const expressions = [{ expressionId: 20, name: 'paid', expr: "orders.status = '30' /* see [[orders_store]] */ AND '[[not_a_cite]]' <> ''" }];
const graph = {
    columns: { 100: { exprCount: 1, testCount: 2 } },
    joins: { 10: { columnIds: [], tableIds: [1, 2], unchecked: [] }, 11: { columnIds: [], tableIds: [1, 3], unchecked: [] } },
    expressions: { 20: { columnIds: [100], tableIds: [1], unchecked: ['region_name'] } }
};
const idx = buildSlIndex({ models, joins, expressions, graph });

test('SQL 속 식별자는 분석기가 푼 Element 목록 안에서만 잇는다', () => {
    const status = { element: { columnId: 100, name: 'status', column: 'STATUS' }, model: models[0] };
    const storeStatus = { element: { columnId: 200, name: 'status', column: 'STATUS' }, model: models[1] };
    assert.equal(resolveIdentifier('orders', 'status', [status]), status);
    assert.equal(resolveIdentifier('ORDERS', 'STATUS', [status]), status, '물리 이름·대소문자도 같다');
    assert.equal(resolveIdentifier(null, 'status', [status]), status);
    assert.equal(resolveIdentifier(null, 'status', [status, storeStatus]), null, '한정자 없이 둘에 맞으면 잇지 않는다');
    assert.equal(resolveIdentifier('store', 'status', [status, storeStatus]), storeStatus);
    assert.equal(resolveIdentifier(null, 'amount', [status]), null, '목록 밖의 이름은 잇지 않는다');
});

test('[[인용]] 은 SQL 에서는 주석 안의 것만, 설명에서는 어디서나', () => {
    assert.deepEqual(citedNames(expressions[0].expr, true), ['orders_store']);
    assert.deepEqual(citedNames('see [[orders]] and [[a.b]]', false), ['orders', 'a.b']);
    assert.deepEqual(idx.citedBy(r => r.kind === 'join' && r.item === joins[0]).map(c => c.item.name), ['paid']);
    assert.deepEqual(idx.citedBy(r => r.kind === 'table' && r.item === models[0]).map(c => c.kind), ['join']);
});

test('Join 의 Model 은 분석기의 tableIds 이고, 1-hop 이웃이 그것을 따른다', () => {
    assert.deepEqual(idx.joinNeighbors(models[0]).map(n => n.model.name).sort(), ['customer', 'store']);
    assert.deepEqual(idx.usersOfElement({ columnId: 100 }).map(u => u.item.name), ['paid']);
});

test('그래프가 없으면(읽기 화면) 참조는 비고 나머지는 선다', () => {
    const bare = buildSlIndex({ models, joins, expressions });
    assert.equal(bare.hasGraph, false);
    assert.deepEqual(bare.refs('expression', expressions[0]).columnIds, []);
    assert.equal(bare.citedBy(r => r.kind === 'join' && r.item === joins[0]).length, 1);
});

test('[[이름]] 은 Expression·Join 이 먼저이고, 그다음 Semantic Context Skill 이다 — Memory 는 가리키지 않는다', () => {
    const contexts = [
        { id: 1, kind: 'SKILL', title: '불량 원인', citations: [{ name: 'orders.status', targetKind: 'COLUMN', status: 'LIVE' }, { name: 'paid', targetKind: 'EXPRESSION', status: 'LIVE' }] },
        { id: 2, kind: 'MEMORY', title: 'paid', citations: [{ name: 'orders', targetKind: 'TABLE', status: 'LIVE' }] },
        { id: 3, kind: 'SKILL', title: 'v1.2 규칙', citations: [{ name: 'gone', targetKind: 'EXPRESSION', status: 'MISSING' }] },
        { id: 4, kind: 'MEMORY', title: '조회 규칙', citations: [] }
    ];
    const withCtx = buildSlIndex({ models, joins, expressions, graph, contexts });
    assert.equal(withCtx.resolveCitation('paid').kind, 'expression', '같은 이름이면 Semantic Layer 노드가 이긴다');
    assert.equal(withCtx.resolveCitation(' 불량 원인 ').item.id, 1);
    assert.equal(withCtx.resolveCitation('v1.2 규칙').item.id, 3, '점이 있어도 Semantic Table 이 아니면 항목 이름이다');
    assert.equal(withCtx.resolveCitation('orders.status').kind, 'column');
    assert.equal(withCtx.resolveCitation('조회 규칙'), null, 'Memory 의 이름은 인용이 가리키는 대상이 아니다');
    const citing = withCtx.contextsCiting(r => r.kind === 'table' && r.item === models[0]);
    assert.deepEqual(citing.map(c => c.item.id), [2]);
    assert.deepEqual(withCtx.contextsCiting(r => r.kind === 'column' && r.model === models[0]).map(c => c.citation.name), ['orders.status']);
    assert.deepEqual(withCtx.contextsCiting(r => r.kind === 'expression').map(c => c.item.id), [1], '없는 대상의 인용은 어느 노드도 가리키지 않는다');
});

test('인용은 Expression·Join, Skill, table, table 과 column 순으로 풀고, 이름은 대소문자까지 같아야 가리킨다', () => {
    const contexts = [
        { id: 5, kind: 'SKILL', title: 'store', citations: [] },
        { id: 6, kind: 'SKILL', title: 'orders.status', citations: [] },
        { id: 7, kind: 'SKILL', title: 'Paid', citations: [] }
    ];
    const ms = models.concat([{ tableId: 5, name: 'a_sales', tableName: 'SALES' }, { tableId: 6, name: 'b_sales', tableName: 'SALES' }]);
    const desc = [{ tableId: 9, name: 'note', tableName: 'NOTE', description: 'see [[PAID]] and [[orders_Store]] and [[ORDERS]]' }];
    const x = buildSlIndex({ models: ms.concat(desc), joins, expressions, graph, contexts });
    assert.equal(x.resolveCitation('store').item.id, 5, '같은 이름이면 Skill 이 table 보다 먼저다');
    assert.equal(x.resolveCitation('orders.status').item.id, 6, 'Skill 이 table 과 column 보다 먼저다');
    assert.equal(x.resolveCitation('Paid').item.id, 7, '대소문자만 다른 Expression 이 아니라 그 이름의 Skill 이다');
    assert.equal(x.resolveCitation('paid').kind, 'expression');
    assert.equal(x.resolveCitation('PAID'), null, 'Expression 이름은 대소문자까지 같아야 가리킨다');
    assert.equal(x.resolveCitation('Orders_Store'), null, 'Join 이름도 그렇다');
    assert.equal(x.resolveCitation('STORE.x').model, ms[1], 'table 자리는 대소문자를 가리지 않는다');
    assert.equal(x.resolveCitation('CUSTOMER').item, ms[2], '물리 table 이름으로도 가리킨다');
    assert.equal(x.resolveCitation('SALES'), null, '물리 이름을 든 Semantic Table 이 둘이면 어느 쪽도 아니다');
    assert.deepEqual(x.citedBy(r => r.kind === 'expression' && r.item === expressions[0]).map(c => c.item.name), [], '대소문자가 다른 인용은 그 Expression 을 가리키지 않는다');
    assert.deepEqual(x.citedBy(r => r.kind === 'join' && r.item === joins[0]).map(c => c.item.name), ['paid']);
    assert.deepEqual(x.citedBy(r => r.kind === 'table' && r.item === ms[0]).map(c => c.item.name), ['orders_customer', 'note']);
});

test('Semantic Table Map 의 칸 배치는 같은 입력이면 같은 그림이고, Join 이 가장 많은 Semantic Table 이 가운데 열에, 이웃은 바로 옆 열에 선다', () => {
    const ids = ['fact', 'd1', 'd2', 'd3', 'd4', 'sub', 'x', 'y'];
    const edges = [['fact', 'd1'], ['fact', 'd2'], ['fact', 'd3'], ['fact', 'd4'], ['d1', 'sub'], ['x', 'y']];
    const a = gridLayout(ids, edges), b = gridLayout(ids, edges);
    assert.deepEqual(a, b);
    const mid = (a.cols - 1) / 2;
    assert.equal(a.pos.fact.col, mid);
    for (const d of ['d1', 'd2', 'd3', 'd4']) assert.equal(Math.abs(a.pos[d].col - mid), 1, d);
    assert.equal(Math.abs(a.pos.sub.col - mid), 2, '두 걸음 떨어진 것은 두 열 밖');
    assert.equal(Math.sign(a.pos.sub.col - mid), Math.sign(a.pos.d1.col - mid), '부모 쪽을 따른다');
    const cells = ids.map(id => a.pos[id].col + ':' + a.pos[id].row);
    assert.equal(new Set(cells).size, ids.length, '두 Model 이 한 칸에 서지 않는다');
    const big = Math.max(...['fact', 'd1', 'd2', 'd3', 'd4', 'sub'].map(id => a.pos[id].row));
    assert.ok(a.pos.x.row > big && a.pos.y.row > big, '작은 덩어리는 큰 덩어리 아래에');
});

// 한글은 영문의 두 배 가까이 넓다 — 글자 수로 어림하면 상자 밖으로 넘친다.
const measure = (text) => [...String(text)].reduce((w, ch) => w + (ch >= '\u1100' ? 12 : 7), 0);
const mapModels = ['txn', 'cust', 'acct', 'date', 'prod', 'brch', 'card', 'loan', 'coll', 'fx'].map(k => ({ key: k, label: k, sub: 'DW.TB_' + k.toUpperCase(), meta: 'Join' }));
mapModels[1].label = '고객기본정보월말스냅샷확장속성이력포함';
const mapJoins = [['txn', 'cust'], ['txn', 'acct'], ['txn', 'prod'], ['txn', 'brch'], ['txn', 'date'], ['acct', 'cust'], ['acct', 'prod'],
    ['card', 'cust'], ['card', 'date'], ['card', 'fx'], ['loan', 'cust'], ['loan', 'coll'], ['loan', 'acct'], ['brch', 'cust'], ['card', 'brch']]
    .map(([a, b], i) => ({ key: 'j' + i, label: a + '_' + b + '_조인', modelKeys: [a, b] }));
const mapExtras = ['일평균잔액', '순입금액', '거래건수', '활동고객수', '신규고객수', '연령대', '원화환산승인금액', '승인취소율', '해외결제비중', '월말잔액_전월대비_증감률']
    .map((label, i) => ({ key: 'x' + i, label, modelKeys: i === 3 ? ['txn', 'cust'] : [['acct', 'txn', 'txn', 'txn', 'cust', 'cust', 'card', 'card', 'card', 'acct'][i]] }));

function overlap(a, b) { return a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h; }
function segments(geo) {
    return geo.routes.flatMap((r, ri) => r.pts.slice(1).map((q, i) => ({ ri, i, p: r.pts[i], q })));
}

test('Semantic Table Map 의 Join 선은 상자를 가로지르지 않고, 다른 선과 한 자리에 포개지지 않으며, 넘는 교차는 모두 표시되고, 이름표끼리 겹치지 않는다', () => {
    const geo = mapGeometry(mapModels, mapJoins, mapExtras, measure, {});
    assert.deepEqual(geo, mapGeometry(mapModels, mapJoins, mapExtras, measure, {}), '같은 입력이면 같은 그림');
    const segs = segments(geo), boxes = Object.values(geo.boxes);
    for (const s of segs) {
        const r = { x: Math.min(s.p[0], s.q[0]), y: Math.min(s.p[1], s.q[1]), w: Math.abs(s.q[0] - s.p[0]) || 0.1, h: Math.abs(s.q[1] - s.p[1]) || 0.1 };
        for (const b of boxes) assert.ok(!overlap(r, { x: b.x + 1, y: b.y + 1, w: b.w - 2, h: b.h - 2 }), `선 ${s.ri} 이 상자 ${b.key} 를 지난다`);
    }
    for (const a of segs) for (const b of segs) {
        if (a.ri >= b.ri) continue;
        const ah = a.p[1] === a.q[1], bh = b.p[1] === b.q[1];
        if (ah !== bh) continue;
        const [fix, lo, hi] = ah ? [1, 0, 0] : [0, 1, 1];
        if (a.p[fix] !== b.p[fix]) continue;
        const span = Math.min(Math.max(a.p[lo], a.q[lo]), Math.max(b.p[hi], b.q[hi])) - Math.max(Math.min(a.p[lo], a.q[lo]), Math.min(b.p[hi], b.q[hi]));
        assert.ok(span <= 0, `선 ${a.ri} 과 ${b.ri} 가 포개진다`);
    }
    let crossings = 0;
    for (const h of segs) for (const v of segs) {
        if (h.ri === v.ri || h.p[1] !== h.q[1] || v.p[0] !== v.q[0]) continue;
        const x = v.p[0], y = h.p[1];
        if (x > Math.min(h.p[0], h.q[0]) + geo.hop + 1 && x < Math.max(h.p[0], h.q[0]) - geo.hop - 1 && y > Math.min(v.p[1], v.q[1]) + 1 && y < Math.max(v.p[1], v.q[1]) - 1) {
            crossings++;
            assert.ok(geo.routes[h.ri].hops.some(([i, hx]) => i === h.i && hx === x), `선 ${h.ri} 이 ${v.ri} 를 넘는 자리가 표시되지 않았다`);
        }
    }
    assert.ok(crossings > 0, '예시 그림에는 교차가 있다');
    const tags = geo.routes.map(r => ({ x: r.label.x - r.label.w / 2, y: r.label.y - r.label.h / 2, w: r.label.w, h: r.label.h }));
    tags.forEach((a, i) => tags.forEach((b, k) => { if (i < k) assert.ok(!overlap(a, b), `Join 이름표 ${i} 와 ${k} 가 겹친다`); }));
});

test('Semantic Table Map 의 상자 글자와 Expression 칩은 상자 안에 들고, 칩끼리 겹치지 않는다', () => {
    const geo = mapGeometry(mapModels, mapJoins, mapExtras, measure, {});
    for (const b of Object.values(geo.boxes)) {
        assert.ok(measure(b.label) <= b.w - 20, `${b.key} 이름이 상자 밖으로 넘친다`);
        assert.ok(measure(b.sub) <= b.w - 20, `${b.key} table 이 상자 밖으로 넘친다`);
        const rects = b.chips.map(c => ({ x: 8 + c.dx, y: geo.baseH + 6 + c.line * (geo.chipH + geo.chipGap), w: c.w, h: geo.chipH }));
        rects.forEach((r, i) => {
            assert.ok(r.x >= 0 && r.x + r.w <= b.w && r.y + r.h <= b.h, `${b.key} 의 칩 ${i} 가 상자 밖에 있다`);
            rects.forEach((o, k) => { if (i < k) assert.ok(!overlap(r, o), `${b.key} 의 칩 ${i} 와 ${k} 가 겹친다`); });
        });
    }
    assert.equal(geo.boxes.cust.labelCut, true, '긴 이름은 줄였다고 알린다(tooltip 이 전체를 보인다)');
    const placed = Object.values(geo.boxes).flatMap(b => b.chips.flatMap(c => c.more || [c.label]));
    assert.deepEqual(placed.slice().sort(), mapExtras.map(x => x.label).sort(), '넘쳐 접힌 칩도 "+n" 이 이름을 다 갖고 있다');
});

test('Semantic Table Map 에서 사람이 옮긴 칸이 칸 배치를 이기고, 그 칸들과 겹치는 Semantic Table 은 빈 칸으로 비킨다', () => {
    const base = mapGeometry(mapModels, mapJoins, [], measure, {});
    const cellOf = (geo, k) => ({ col: geo.boxes[k].col, row: geo.boxes[k].row });
    // 화면은 놓을 때마다 모든 상자의 칸을 넘긴다 — 놓은 칸의 Model 과 자리를 바꾼 뒤의 것
    const all = Object.fromEntries(Object.keys(base.boxes).map(k => [k, cellOf(base, k)]));
    const swapped = Object.assign({}, all, { fx: all.loan, loan: all.fx });
    const moved = mapGeometry(mapModels, mapJoins, [], measure, swapped);
    assert.deepEqual(cellOf(moved, 'fx'), all.loan);
    assert.deepEqual(cellOf(moved, 'loan'), all.fx);
    assert.deepEqual(cellOf(moved, 'txn'), all.txn, '옮기지 않은 Model 은 그대로');
    const partial = mapGeometry(mapModels, mapJoins, [], measure, { fx: all.loan });
    const cells = Object.values(partial.boxes).map(b => b.col + ':' + b.row);
    assert.equal(new Set(cells).size, cells.length, '두 Model 이 한 칸에 서지 않는다');
});
