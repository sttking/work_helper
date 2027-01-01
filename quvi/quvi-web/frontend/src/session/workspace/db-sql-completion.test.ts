// Purpose: refactor-safety — SQL 편집기 자동완성 공급자가 문맥마다 web_quvi 와 같은 후보를 같은 글자로 낸다: FROM 뒤의 테이블, `별칭.`
// 뒤의 그 테이블 컬럼, JOIN 뒤 조인이 정의된 테이블(조건까지), 코드 컬럼 비교 자리의 코드값, 스페이스로는 그 자리 전용 후보만.
import { expect, test, vi } from 'vitest';

vi.mock('./data-api', () => ({ dataLookup: vi.fn() }));

import { dataLookup } from './data-api';
import { SqlCompletion, quoteIdent, type SqlMonaco, type MonacoTextModel, type MonacoPosition } from './db-sql-completion';
import { SqlCatalog } from './db-sql-catalog';
import { ChatState } from './state';

vi.mocked(dataLookup).mockImplementation(async (_session, tool, params = {}) => {
  if (tool === 'tables.list') {
    return { tables: [{ name: 'orders', description: '주문' }, { name: 'customers', description: '고객' }, { name: '매출' }], count: 3 };
  }
  if (tool === 'code-mapping.lookup') {
    if (!params.columnHint) return { mappings: [{ columnHint: 'GRADE_CD' }], count: 1 };
    return { columnHint: 'GRADE_CD', entries: [{ name: '골드', codeValues: ['G'] }, { name: '실버', codeValues: ['S', 'S2'] }], total: 2 };
  }
  if (tool === 'tables.shaped-columns') {
    return { tables: (params.tables as string[]).map((name) => ({ name, accessApplied: false })) };
  }
  return {
    dialect: 'PostgreSQL',
    tables: (params.tables as string[]).map((name) => ({
      orders: { name: 'orders', physical: 'ORD_T', columns: [
        { name: 'amount', physical: 'AMT', type: 'number', description: '주문 금액' }, { name: 'cust_id', type: 'integer' }] },
      customers: { name: 'customers', columns: [
        { name: 'cust_id', type: 'integer' }, { name: 'grade', physical: 'GRADE_CD', type: 'varchar', label: '등급' }] },
      매출: { name: '매출', columns: [{ name: 'Amount', type: 'number' }] },
    } as Record<string, object>)[name]).filter(Boolean),
    expressions: [],
    joins: [{ name: '주문 고객', expr: 'LEFT JOIN customers ON orders.cust_id = customers.cust_id' }],
  };
});

type Provider = { provideCompletionItems: Function; resolveCompletionItem: Function };
let completion: Provider;
let hoverProvider: { provideHover: Function };
const monaco: SqlMonaco = {
  languages: {
    registerCompletionItemProvider: (_language, provider) => { completion = provider as Provider; },
    registerHoverProvider: (_language, provider) => { hoverProvider = provider as typeof hoverProvider; },
    CompletionTriggerKind: { TriggerCharacter: 1 },
    CompletionItemKind: { Text: 0, Class: 1, Field: 2, Keyword: 3, Function: 4, EnumMember: 5, Reference: 6, Variable: 7 },
    CompletionItemInsertTextRule: { InsertAsSnippet: 4 },
  },
  Range: class {
    constructor(readonly a: number, readonly b: number, readonly c: number, readonly d: number) {}
  },
};

/** 한 줄 문서. `|` 자리가 커서다. */
function modelOf(withCursor: string): { model: MonacoTextModel; position: MonacoPosition } {
  const at = withCursor.indexOf('|');
  const text = withCursor.replace('|', '');
  const model: MonacoTextModel = {
    getValue: () => text,
    getOffsetAt: (p) => p.column - 1,
    getPositionAt: (o) => ({ lineNumber: 1, column: o + 1 }),
    getWordAtPosition: (p) => {
      const re = /[\p{L}\p{N}_$#]+/gu;
      for (let m = re.exec(text); m; m = re.exec(text)) {
        if (m.index <= p.column - 1 && p.column - 1 <= m.index + m[0].length) {
          return { word: m[0], startColumn: m.index + 1, endColumn: m.index + m[0].length + 1 };
        }
      }
      return null;
    },
    getLineContent: () => text,
  };
  return { model, position: { lineNumber: 1, column: at + 1 } };
}

async function suggest(withCursor: string, trigger: string | null = null) {
  const { model, position } = modelOf(withCursor);
  const context = trigger ? { triggerKind: 1, triggerCharacter: trigger } : { triggerKind: 0 };
  const result = await completion.provideCompletionItems(model, position, context, { isCancellationRequested: false });
  return result.suggestions as { label: { label: string; detail?: string; description?: string }; insertText: string }[];
}

ChatState.currentSessionId = 'session-completion';
SqlCompletion.register(monaco);

test('FROM 뒤 스페이스로는 테이블만, Semantic Layer 이름으로 뜬다', async () => {
  const items = await suggest('SELECT * FROM |', ' ');
  expect(items.map((i) => i.label.label)).toEqual(['orders', 'customers', '매출']);
  expect(items[0].label.description).toBe('주문');
});

test('별칭 뒤 점에는 그 테이블 컬럼이 Semantic Layer 이름으로 들고, DB 이름으로도 찾힌다', async () => {
  const items = await suggest('SELECT o.| FROM orders o', '.');
  expect(items.map((i) => [i.label.label, i.label.detail, i.label.description])).toEqual([
    ['amount', '  주문 금액', 'o · number'], ['cust_id', '', 'o · integer'],
  ]);
  const byPhysical = await suggest('SELECT o.am| FROM orders o');
  expect(byPhysical.map((i) => i.insertText)).toEqual(['amount']);
});

test('JOIN 뒤에는 조인이 정의된 테이블이 조건까지 한 번에 든다 — 조인을 알리는 앞 테이블의 답을 기다려서', async () => {
  ChatState.currentSessionId = 'session-join';
  try {
    const items = await suggest('SELECT * FROM orders o JOIN |', ' ');
    expect(items[0].insertText).toBe('customers ON o.cust_id = customers.cust_id');
    expect(SqlCatalog.peek(0)!.tables.map((t) => t.name)).toEqual(['orders', 'customers', '매출']);
  } finally {
    ChatState.currentSessionId = 'session-completion';
  }
});

test('코드 컬럼 비교 자리에는 이름으로 고른 코드값이 들고, 코드 여럿을 가리키는 이름은 IN 안에서 그 값을 전부 넣는다', async () => {
  // quvi-data 의 ExecuteSql 은 리터럴을 쓴 그대로 돌린다 — 이름을 넣으면 아무 행과도 맞지 않는다.
  const compared = await suggest('SELECT * FROM customers c WHERE c.grade = |', ' ');
  expect(compared.map((i) => [i.label.label, i.label.detail, i.insertText])).toEqual([
    ['골드', '  G', "'G'"], ['실버', '  S', "'S'"], ['실버', '  S2', "'S2'"],
  ]);
  const listed = await suggest("SELECT * FROM customers c WHERE c.grade IN ('|", "'");
  expect(listed.map((i) => [i.label.label, i.label.detail, i.insertText])).toEqual([
    ['골드', '  G', "G'"], ['실버', '  S, S2', "S', 'S2'"],
  ]);
});

test('PostgreSQL 에서 접히는 방향과 다른 철자는 인용하고, 한글 이름은 그대로 둔다', async () => {
  expect(quoteIdent('Amount', 'POSTGRESQL')).toBe('"Amount"');
  expect(quoteIdent('amount', 'POSTGRESQL')).toBe('amount');
  expect(quoteIdent('매출', 'POSTGRESQL')).toBe('매출');
});

test('hover 는 DB 이름을 머리에, Semantic Layer 이름과 설명을 그 아래 둔다', async () => {
  const catalog = (await SqlCatalog.load(0))!;
  await catalog.ensureColumns([catalog.resolveTable('orders')]);
  const { model, position } = modelOf('SELECT o.am|ount FROM orders o');
  const shown = hoverProvider.provideHover(model, position);
  expect(shown.contents[0].value).toBe('**o\\.AMT** `number`\n\nSemantic Layer: amount\n\n주문 금액');
});
