// web_quvi chat-js/chat/db-sql-completion.js 를 옮긴 것. 후보 이름은 Semantic Layer 이름이다(quvi-data 가 그 이름으로 받고 실행 전에
// DB 이름으로 푼다) — DB 이름(physical)은 찾기 재료와 hover 머리에만 든다.
/**
 * SqlCompletion — Monaco 에 붙는 자동완성·hover 공급자. 문맥은 {@link analyze}, 재료는 {@link SqlCatalog}
 * 가 갖고, 여기는 둘을 이어 후보를 고르고 순서를 매긴다.
 *
 * <b>입력 한 번의 비용을 스키마 크기와 떼어 놓는 것</b>이 설계의 중심이다:
 * - 문맥이 먼저 후보 종류를 좁힌다(FROM 뒤면 테이블만, `o.` 뒤면 그 테이블 컬럼만).
 * - 걸러 낸 뒤 {@link MAX_ITEMS} 개만 Monaco 에 넘기고, 잘렸으면 `incomplete` 로 알린다 — Monaco 는 다음
 *   글자에서 다시 묻고, 그때는 앞글자가 늘어 후보가 줄어 있다.
 * - 컬럼·코드가 아직 안 왔으면 짧게만 기다리고 있는 것으로 답한다. 늦게 온 것은 다음 글자부터 뜬다.
 *
 * 스페이스로는 FROM·JOIN·ON·비교 연산자 뒤에서만 목록이 뜬다. 모든 공백에 목록을 띄우면 문장을 치는
 * 내내 목록이 손을 가린다.
 */

import { t } from '../../i18n';
import { analyze, referencedTables, dialectOptions, type AnalyzedContext, type Ref, type Cte, type Word } from './db-sql-context';
import { SqlCatalog, chosungOf, type Catalog, type ColumnEntry, type TableEntry, type Label } from './db-sql-catalog';
import { DbSources } from './db-sources';

/** Monaco 에 한 번에 넘기는 후보 수. 넘으면 잘라서 넘기고 다음 글자에서 다시 받는다. */
const MAX_ITEMS = 300;
/** 첫 카탈로그를 기다리는 한도. 넘기면 키워드만으로 답하고 다음 글자에서 다시 묻는다. */
const CATALOG_WAIT_MS = 1500;
/** 문장에 막 등장한 테이블의 컬럼을 기다리는 한도. */
const COLUMN_WAIT_MS = 700;

const LOWER_FOLD = new Set(['POSTGRESQL', 'REDSHIFT', 'DUCKDB']);
const UPPER_FOLD = new Set(['ORACLE', 'DB2', 'SNOWFLAKE', 'TIBERO']);
// SQLite 의 "…" 는 그 이름의 컬럼이 없으면 문자열로 되읽힌다 — 백틱은 언제나 식별자다.
const BACKTICK = new Set(['MYSQL', 'MARIA', 'BIGQUERY', 'DATABRICKS', 'SQLITE']);

const KEYWORDS = [
  'SELECT', 'FROM', 'WHERE', 'JOIN', 'LEFT JOIN', 'INNER JOIN', 'RIGHT JOIN', 'FULL OUTER JOIN',
  'CROSS JOIN', 'ON', 'USING', 'GROUP BY', 'ORDER BY', 'HAVING', 'LIMIT', 'OFFSET', 'UNION', 'UNION ALL',
  'INTERSECT', 'EXCEPT', 'WITH', 'AS', 'AND', 'OR', 'NOT', 'IN', 'IS NULL', 'IS NOT NULL', 'LIKE',
  'BETWEEN', 'EXISTS', 'CASE', 'WHEN', 'THEN', 'ELSE', 'END', 'DISTINCT', 'ASC', 'DESC', 'OVER',
  'PARTITION BY', 'NULL', 'TRUE', 'FALSE',
];

const FUNCTIONS = [
  'COUNT', 'SUM', 'AVG', 'MIN', 'MAX', 'COALESCE', 'NULLIF', 'CAST', 'ROUND', 'FLOOR', 'CEIL', 'ABS',
  'UPPER', 'LOWER', 'TRIM', 'LTRIM', 'RTRIM', 'LENGTH', 'SUBSTRING', 'REPLACE', 'CONCAT', 'EXTRACT',
  'CURRENT_DATE', 'CURRENT_TIMESTAMP', 'ROW_NUMBER', 'RANK', 'DENSE_RANK', 'LAG', 'LEAD',
  'FIRST_VALUE', 'LAST_VALUE',
];
const NO_ARG_FUNCTIONS = new Set(['CURRENT_DATE', 'CURRENT_TIMESTAMP']);

/** 후보 하나 — 카탈로그의 테이블·컬럼이거나 여기서 만든 키워드·별칭·조건·코드. */
interface Entry {
  kind: 'table' | 'cte' | 'column' | 'alias' | 'keyword' | 'function' | 'code' | 'join' | 'condition';
  name: string;
  keys: string[];
  chosung: string[];
  filterText: string;
  lower?: string;
  schema?: string | null;
  type?: string;
  comment?: string;
  models?: TableEntry['models'];
  physical?: string;
  labels?: Label[];
  code?: boolean;
  numeric?: boolean;
  values?: string[];
  column?: string;
  joinText?: string;
  joinDescription?: string;
  origin?: string;
  ref?: Ref;
  outer?: boolean;
}

const KEYWORD_ENTRIES: Entry[] = KEYWORDS.map((k) => ({ kind: 'keyword', name: k, keys: [k.toLowerCase()], chosung: [],
  filterText: k.toLowerCase() }));
const FUNCTION_ENTRIES: Entry[] = FUNCTIONS.map((f) => ({ kind: 'function', name: f, keys: [f.toLowerCase()], chosung: [],
  filterText: f.toLowerCase() }));

const JAMO_ONLY = /^[ㄱ-ㅎ]+$/;

// Monaco 는 AMD 로 실려 타입 꾸러미가 없다 — 여기서 쓰는 만큼만 밝힌다.
export interface MonacoPosition {
  lineNumber: number;
  column: number;
}

export interface MonacoTextModel {
  getValue(): string;
  getOffsetAt(position: MonacoPosition): number;
  getPositionAt(offset: number): MonacoPosition;
  getWordAtPosition(position: MonacoPosition): { word: string; startColumn: number; endColumn: number } | null;
  getLineContent(lineNumber: number): string;
}

interface CompletionContext {
  triggerKind: number;
  triggerCharacter?: string;
}

interface CancellationToken {
  isCancellationRequested: boolean;
}

interface CompletionItem {
  label: { label: string; detail?: string; description?: string };
  kind: number;
  insertText: string;
  insertTextRules?: number;
  filterText: string;
  sortText: string;
  range: unknown;
  documentation?: { value: string };
  quviDoc?: () => string;
}

export interface SqlMonaco {
  languages: {
    registerCompletionItemProvider(language: string, provider: object): unknown;
    registerHoverProvider(language: string, provider: object): unknown;
    CompletionTriggerKind: { TriggerCharacter: number };
    CompletionItemKind: Record<string, number>;
    CompletionItemInsertTextRule: { InsertAsSnippet: number };
  };
  Range: new (startLine: number, startColumn: number, endLine: number, endColumn: number) => unknown;
}

type SourceId = number | string | null | undefined;

let registered = false;

/** 문서 → 그 문서가 볼 소스. 지목이 없는 문서는 지금 활성 소스(SQL 편집기의 탭이 맞춘 값)를 따른다. */
const boundSources = new WeakMap<MonacoTextModel, SourceId>();

function sourceOf(model: MonacoTextModel): SourceId {
  return boundSources.has(model) ? boundSources.get(model) : DbSources.activeId();
}

export const SqlCompletion = {
  /** 한 페이지에 한 번만 — Monaco 의 공급자는 언어 전역이다. */
  register(monaco: SqlMonaco): void {
    if (registered) return;
    registered = true;
    monaco.languages.registerCompletionItemProvider('sql', {
      triggerCharacters: ['.', ' ', "'", '"'],
      provideCompletionItems: (model: MonacoTextModel, position: MonacoPosition, context: CompletionContext,
        token: CancellationToken) => provide(monaco, model, position, context, token),
      resolveCompletionItem: (item: CompletionItem) => {
        if (item.quviDoc && !item.documentation) {
          item.documentation = { value: item.quviDoc() };
        }
        return item;
      },
    });
    monaco.languages.registerHoverProvider('sql', {
      provideHover: (model: MonacoTextModel, position: MonacoPosition) => hover(model, position),
    });
  },

  /**
   * 공급자는 언어 전역이라 SQL 편집기 밖의 편집기(보고서 chip 의 SQL 등)도 같은 공급자를 탄다. 그 문서가
   * 활성 소스가 아닌 곳을 향하면 여기서 지목한다 — {@code null} 은 서버의 기본 좌표다.
   */
  bindSource(model: MonacoTextModel, sourceId: SourceId): void {
    boundSources.set(model, sourceId);
  },

  /** 소스의 카탈로그를 미리 받아 둔다 — 첫 후보 요청이 기다리지 않게. */
  preload(sourceId: SourceId = DbSources.activeId()): void {
    SqlCatalog.load(sourceId);
  },

  /**
   * 입력이 멈췄을 때 부른다 — 문서에 등장한 테이블의 컬럼을 뒤에서 받아 둔다. `o.` 를 치는 순간엔
   * 이미 캐시에 있게 하려는 것이다.
   */
  warm(text: string, sourceId: SourceId = DbSources.activeId()): void {
    const catalog = SqlCatalog.peek(sourceId);
    if (!catalog) {
      SqlCompletion.preload(sourceId);
      return;
    }
    const tables = referencedTables(text, dialectOptions(catalog?.dbType))
      .map((r) => catalog.resolveTable(r.name, r.schema))
      .filter(Boolean);
    if (tables.length > 0) catalog.ensureColumns(tables);
  },
};

function timeout(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function provide(monaco: SqlMonaco, model: MonacoTextModel, position: MonacoPosition, context: CompletionContext,
  token: CancellationToken): Promise<{ suggestions: CompletionItem[]; incomplete?: boolean }> {
  const empty = { suggestions: [] };
  const sourceId = sourceOf(model);
  let catalog = SqlCatalog.peek(sourceId);
  if (!catalog) {
    catalog = await Promise.race([SqlCatalog.load(sourceId), timeout(CATALOG_WAIT_MS).then(() => null)]);
    if (token.isCancellationRequested) return empty;
  }

  const text = model.getValue();
  const offset = model.getOffsetAt(position);
  const ctx = analyze(text, offset, dialectOptions(catalog?.dbType));
  if (ctx.kind === 'none') return empty;

  const trigger = context.triggerKind === monaco.languages.CompletionTriggerKind.TriggerCharacter
    ? context.triggerCharacter : null;
  if (trigger === ' ' && !['table', 'join-table', 'join-condition'].includes(ctx.kind) && !ctx.compare) {
    return empty;
  }
  if ((trigger === "'" || trigger === '"') && ctx.kind !== 'value') return empty;

  const collector = new Collector(ctx.word.needle);
  let incomplete = !catalog;

  if (catalog) {
    const scope = new Scope(catalog, ctx);
    const waitFor = scope.tablesToLoad();
    if (waitFor.length > 0) {
      await Promise.race([catalog.ensureColumns(waitFor), timeout(COLUMN_WAIT_MS)]);
      if (token.isCancellationRequested) return empty;
      incomplete = incomplete || catalog.hasPending(waitFor);
    }

    switch (ctx.kind) {
      case 'table':
        addTables(collector, catalog, ctx);
        break;
      case 'join-table':
        addJoinTables(collector, catalog, scope, ctx);
        addTables(collector, catalog, ctx);
        break;
      case 'join-condition':
        addJoinConditions(collector, catalog, scope, ctx);
        addColumns(collector, scope, ctx);
        break;
      case 'member':
        addMembers(collector, catalog, scope, ctx);
        break;
      case 'value': {
        const done = await addCodes(collector, catalog, scope, ctx, true);
        if (token.isCancellationRequested) return empty;
        incomplete = incomplete || !done;
        break;
      }
      case 'column': {
        if (ctx.compare) {
          const done = await addCodes(collector, catalog, scope, ctx, false);
          if (token.isCancellationRequested) return empty;
          incomplete = incomplete || !done;
          if (trigger === ' ') break;
        }
        addColumns(collector, scope, ctx);
        break;
      }
      default:
        break;
    }
  }

  // 스페이스로 뜬 목록은 그 자리 전용 후보만 — 키워드·함수까지 얹으면 매 공백마다 목록이 뜬 셈이다.
  const general = trigger !== ' ';
  if (general && (ctx.kind === 'column' || ctx.kind === 'join-condition')) {
    if (!ctx.afterExpression) collector.addAll(FUNCTION_ENTRIES, 3);
    addKeywords(collector, ctx, ctx.afterExpression ? 4 : 5);
  } else if (general && ctx.kind === 'keyword') {
    addKeywords(collector, ctx, 4);
  }

  const range = rangeOf(monaco, model, ctx.word, position);
  const suggestions = collector.toItems(monaco, range, catalog, ctx);
  return { suggestions, incomplete: incomplete || collector.truncated };
}

/** 문장이 보는 이름들 — 별칭·테이블·CTE·파생 테이블을 컬럼 목록으로 푼다. */
class Scope {
  readonly catalog: Catalog;
  readonly ctx: AnalyzedContext;
  private readonly cteByLower: Map<string, Cte>;

  constructor(catalog: Catalog, ctx: AnalyzedContext) {
    this.catalog = catalog;
    this.ctx = ctx;
    this.cteByLower = new Map((ctx.ctes || []).map((c) => [c.name.toLowerCase(), c]));
  }

  /** 이 문맥에서 컬럼(과 함께 오는 조인)이 필요한데 아직 캐시에 없는 테이블. */
  tablesToLoad(): TableEntry[] {
    const ctx = this.ctx;
    let refs: Ref[] = [];
    if (ctx.kind === 'member') {
      const qualifier = ctx.qualifier!;
      const ref = this.findRef(qualifier[qualifier.length - 1]);
      if (ref) refs = [ref];
      else {
        const direct = this.catalog.resolveTable(qualifier[qualifier.length - 1],
          qualifier.length > 1 ? qualifier[qualifier.length - 2] : null);
        if (direct && !this.catalog.isSchema(qualifier[qualifier.length - 1])) {
          return this.catalog.columnsOf(direct) ? [] : [direct];
        }
      }
    } else if (['column', 'join-condition', 'value'].includes(ctx.kind)) {
      refs = [...ctx.refs, ...ctx.outerRefs];
    } else if (ctx.kind === 'join-table') {
      // 조인은 GetTableSchema 가 컬럼과 함께 알린다 — 이미 선 테이블의 답이 와야 붙일 테이블을 안다.
      refs = ctx.priorRefs || [];
    }
    const tables: TableEntry[] = [];
    const visit = (ref: Ref, depth: number) => {
      if (depth > 3) return;
      const table = this.physical(ref);
      if (table) {
        if (!this.catalog.columnsOf(table)) tables.push(table);
        return;
      }
      const inner = ref.kind === 'cte' ? ref : this.cteOf(ref);
      (inner?.refs || ref.refs || []).forEach((r) => visit(r, depth + 1));
    };
    refs.forEach((r) => visit(r, 0));
    return tables;
  }

  cteOf(ref: Ref): Cte | null | undefined {
    return ref.kind === 'table' && !ref.schema ? this.cteByLower.get(ref.name!.toLowerCase()) : null;
  }

  /** 참조가 가리키는 카탈로그의 테이블. CTE·파생 테이블이면 null. */
  physical(ref: Ref): TableEntry | null {
    if (ref.kind !== 'table' || this.cteOf(ref)) return null;
    return this.catalog.resolveTable(ref.name, ref.schema);
  }

  /** 별칭이 먼저다 — 별칭을 단 테이블은 SQL 에서 원래 이름으로 부를 수 없다. */
  findRef(name: string): Ref | null {
    const lower = name.toLowerCase();
    const all = [...this.ctx.refs, ...this.ctx.outerRefs];
    return all.find((r) => r.alias?.toLowerCase() === lower)
      || all.find((r) => !r.alias && r.name?.toLowerCase() === lower)
      || all.find((r) => r.name?.toLowerCase() === lower)
      || this.cteByLower.get(lower)
      || null;
  }

  /** 문장에서 이 참조를 부르는 이름. */
  nameOf(ref: Ref): string | null {
    return ref.alias || ref.name;
  }

  columnsOf(ref: Ref, depth = 0): ColumnEntry[] {
    if (depth > 3) return [];
    const table = this.physical(ref);
    if (table) return this.catalog.columnsOf(table) || [];
    const source = ref.kind === 'cte' ? ref : (this.cteOf(ref) || ref);
    const out: ColumnEntry[] = [];
    for (const output of source.outputs || []) {
      if (output.star) {
        const inner = (source.refs || []).filter((r) => !output.qualifier
          || (r.alias || r.name)?.toLowerCase() === output.qualifier.toLowerCase());
        inner.forEach((r) => out.push(...this.columnsOf(r, depth + 1)));
      } else if (output.name) {
        const origin = this.originOf(source, output.name, depth);
        out.push(origin || this.catalog.virtualColumn(output.name, { name: this.nameOf(ref) || '' }));
      }
    }
    return out;
  }

  /** 파생 테이블이 그대로 내보낸 컬럼이면 원래 컬럼의 타입·설명을 잇는다. */
  originOf(source: Ref, name: string, depth: number): ColumnEntry | null {
    const lower = name.toLowerCase();
    for (const r of source.refs || []) {
      const hit = this.columnsOf(r, depth + 1).find((c) => c.lower === lower);
      if (hit) return hit;
    }
    return null;
  }
}

function addTables(collector: Collector, catalog: Catalog, ctx: AnalyzedContext): void {
  for (const cte of ctx.ctes || []) {
    collector.add({ kind: 'cte', name: cte.name, keys: [cte.name.toLowerCase()], chosung: [],
      filterText: cte.name.toLowerCase() }, 0);
  }
  for (const table of catalog.tables) {
    // 운영자가 Semantic Layer 에 올린 테이블이 먼저다 — 질의에 쓰라고 고른 것이다.
    collector.add(table, table.models.length > 0 ? 1 : 2);
  }
}

/** JOIN 뒤 — 이미 FROM 에 선 테이블과 조인이 정의된 테이블은 조건까지 한 번에 넣는다. */
function addJoinTables(collector: Collector, catalog: Catalog, scope: Scope, ctx: AnalyzedContext): void {
  const bindings = bindingsOf(scope, ctx.priorRefs || []);
  if (bindings.size === 0 || catalog.joins.length === 0) return;
  const nameOf = (table: TableEntry) => quoteIdent(table.name, catalog.dbType);
  for (const { table, text, description } of catalog.joinPartners(bindings, nameOf)) {
    // 조건 쪽은 그대로 맨 이름이다 — BigQuery 는 경로로 부른 테이블을 마지막 조각 이름으로 가리킨다.
    const target = bigQueryPath(table, catalog) || nameOf(table);
    collector.add({ ...table, kind: 'join', joinText: text, joinDescription: description }, 0, {
      insert: `${target} ON ${text}`,
    });
  }
}

function addJoinConditions(collector: Collector, catalog: Catalog, scope: Scope, ctx: AnalyzedContext): void {
  if (!ctx.joinTarget) return;
  const target = scope.physical(ctx.joinTarget);
  if (!target) return;
  const priorRefs = ctx.priorRefs || [];
  const bindings = bindingsOf(scope, [...priorRefs, ctx.joinTarget]);
  const seen = new Set<string>();
  for (const cond of catalog.joinConditions(target.lower, bindings)) {
    seen.add(cond.text.toLowerCase());
    collector.add(conditionEntry(cond.text, cond.description, t('chat_db.completion.slJoin')), 0);
  }

  // 정의된 조인이 없으면 이름이 같은 키 컬럼으로 짐작한다 — 업무 DB 는 FK 가 없는 경우가 흔하다.
  const targetColumns = catalog.columnsOf(target) || [];
  const keyLike = /(^id$|_id$|_cd$|_code$|_no$|_key$|_seq$)/i;
  for (const prior of priorRefs) {
    const table = scope.physical(prior);
    if (!table) continue;
    const priorColumns = new Set((catalog.columnsOf(table) || []).map((c) => c.lower));
    for (const column of targetColumns) {
      if (!keyLike.test(column.name) || !priorColumns.has(column.lower)) continue;
      const text = `${scope.nameOf(prior)}.${quoteIdent(column.name, catalog.dbType)} = `
        + `${scope.nameOf(ctx.joinTarget)}.${quoteIdent(column.name, catalog.dbType)}`;
      if (seen.has(text.toLowerCase())) continue;
      seen.add(text.toLowerCase());
      collector.add(conditionEntry(text, '', t('chat_db.completion.sameNameKey')), 1);
    }
  }
}

function conditionEntry(text: string, description: string, origin: string): Entry {
  return { kind: 'condition', name: text, keys: [text.toLowerCase()], chosung: [], filterText: text.toLowerCase(),
    joinDescription: description, origin };
}

/** 테이블(소문자) → 문장이 부르는 이름. 같은 테이블이 두 번 선 경우는 어느 쪽인지 몰라 뺀다. */
function bindingsOf(scope: Scope, refs: Ref[]): Map<string, string> {
  const bindings = new Map<string, string>();
  const duplicated = new Set<string>();
  for (const ref of refs) {
    const table = scope.physical(ref);
    if (!table) continue;
    if (bindings.has(table.lower)) duplicated.add(table.lower);
    bindings.set(table.lower, scope.nameOf(ref)!);
  }
  duplicated.forEach((d) => bindings.delete(d));
  return bindings;
}

function addMembers(collector: Collector, catalog: Catalog, scope: Scope, ctx: AnalyzedContext): void {
  const qualifier = ctx.qualifier!;
  const last = qualifier[qualifier.length - 1];
  const ref = scope.findRef(last);
  if (ref) {
    scope.columnsOf(ref).forEach((c) => collector.add(c, c.labels?.length ? 0 : 1, {
      description: scope.nameOf(ref) || undefined,
    }));
    return;
  }
  if (catalog.isSchema(last)) {
    catalog.tables.filter((tb) => tb.schema?.toLowerCase() === last.toLowerCase())
      .forEach((tb) => collector.add(tb, tb.models.length > 0 ? 0 : 1));
    return;
  }
  // FROM 을 아직 안 쓴 채 `테이블.` 부터 치는 경우.
  const table = catalog.resolveTable(last, qualifier.length > 1 ? qualifier[qualifier.length - 2] : null);
  ((table && catalog.columnsOf(table)) || []).forEach((c) => collector.add(c, 1, { description: table!.name }));
}

function addColumns(collector: Collector, scope: Scope, ctx: AnalyzedContext): void {
  const primary = ctx.refs;
  // 두 테이블에 같은 이름이 있으면 한정해서 넣는다 — 안 그러면 DB 가 모호하다고 거부한다.
  const counts = new Map<string, number>();
  const perRef = primary.map((ref) => {
    const columns = scope.columnsOf(ref);
    columns.forEach((c) => counts.set(c.lower, (counts.get(c.lower) || 0) + 1));
    return { ref, columns };
  });
  const dbType = scope.catalog.dbType;
  for (const { ref, columns } of perRef) {
    const refName = scope.nameOf(ref);
    for (const column of columns) {
      const ambiguous = counts.get(column.lower)! > 1 && refName;
      collector.add(column, column.labels?.length ? 1 : 2, {
        description: refName || undefined,
        insert: ambiguous ? `${refName}.${quoteIdent(column.name, dbType)}` : undefined,
      });
    }
    if (refName) {
      collector.add({ kind: 'alias', name: refName, keys: [refName.toLowerCase()], chosung: [],
        filterText: refName.toLowerCase(), ref }, 2);
    }
  }
  for (const ref of ctx.outerRefs) {
    const refName = scope.nameOf(ref);
    if (!refName) continue;
    collector.add({ kind: 'alias', name: refName, keys: [refName.toLowerCase()], chosung: [],
      filterText: refName.toLowerCase(), ref, outer: true }, 3);
  }
}

/**
 * 비교 대상 컬럼에 Code Mapping 이 걸려 있으면 코드 목록. 넣는 것은 코드값이다 — 사용자가 쓴 문장과 DB 에 간
 * 문장이 같아야 결과를 문장으로 설명할 수 있다. 후보의 이름은 코드명이라 사람은 이름으로 고른다.
 *
 * 이름 하나가 코드 여럿을 가리키면 `IN (…` 안에서는 그 값을 전부 넣고, `=` 같은 비교 뒤에는 값마다 후보를 하나씩 낸다.
 * web_quvi 는 여기서 이름을 넣었다(실행 전 치환이 여럿으로 폈다) — quvi-data 의 ExecuteSql 은 리터럴을 쓴 그대로 돌려
 * 이름은 아무 행과도 맞지 않는다. 코드값이 없는 이름만 이름 그대로 넣는다.
 *
 * @param inString 커서가 이미 따옴표 안인가. 아니면 따옴표까지 넣는다.
 * @return 서버 목록을 끝까지 받았는지. 거짓이면 다음 글자에서 다시 묻는다.
 */
async function addCodes(collector: Collector, catalog: Catalog, scope: Scope, ctx: AnalyzedContext,
  inString: boolean): Promise<boolean> {
  const { column, qualifier, inList } = ctx.compare!;
  if (!catalog.isCodeColumn(column)) return true;
  const owner = qualifier ? scope.findRef(qualifier) : null;
  const columnEntry = owner ? scope.columnsOf(owner).find((c) => c.lower === column.toLowerCase()) : null;
  const numeric = !!columnEntry?.numeric;
  const result = await catalog.codes(column, inString ? ctx.word.needle : '');
  const quote = inString ? ctx.word.stringQuote || "'" : "'";
  const literal = (value: string) => (numeric && /^-?\d+(\.\d+)?$/.test(value)
    ? value : `'${escapeLiteral(value, "'", catalog.dbType)}'`);
  for (const code of result.codes) {
    const values = (code.values || []).map(String);
    const picks = values.length === 0 ? [[code.name]] : inList ? [values] : values.map((v) => [v]);
    for (const pick of picks) {
      let insert: string;
      if (inString) {
        // 이미 연 따옴표 안이다 — 값 사이만 따옴표로 닫고 연다.
        const body = pick.map((v) => escapeLiteral(v, quote, catalog.dbType)).join(`${quote}, ${quote}`);
        insert = ctx.word.openString ? `${body}${quote}` : body;
      } else {
        insert = values.length === 0 ? `'${escapeLiteral(code.name, "'", catalog.dbType)}'` : pick.map(literal).join(', ');
      }
      collector.add(searchableCode({ name: code.name, values: values.length === 0 ? [] : pick }, column), 0, { insert });
    }
  }
  return !result.truncated;
}

/** BigQuery 문자열은 따옴표를 겹쳐 쓰지 않고 `\` 로 막는다(`"…"` 문자열도 있다). */
function escapeLiteral(value: string, quote: string, dbType: string): string {
  if (dbType === 'BIGQUERY') return value.replace(/\\/g, '\\\\').split(quote).join(`\\${quote}`);
  return value.split(quote).join(quote + quote);
}

function searchableCode(code: { name: string; values?: string[] }, column: string): Entry {
  const values = code.values || [];
  const keys = [code.name.toLowerCase(), ...values.map((v) => String(v).toLowerCase())];
  const chosung = [chosungOf(code.name)].filter(Boolean);
  return { kind: 'code', name: code.name, values, column, keys, chosung,
    filterText: [...keys, ...chosung].join(' ') };
}

function addKeywords(collector: Collector, ctx: AnalyzedContext, rank: number): void {
  const preferred = new Set(ctx.preferred || []);
  for (const entry of KEYWORD_ENTRIES) {
    collector.add(entry, preferred.has(entry.name) ? 0 : rank);
  }
}

interface Overrides {
  description?: string;
  insert?: string;
}

interface Collected {
  entry: Entry;
  rank: number;
  score: number;
  overrides: Overrides;
}

interface Place {
  inPath: boolean;
  closePath: string;
  qualify: boolean;
}

/**
 * 후보를 모아 순서를 매기고 상한에서 자른다. 여기서 쓰는 점수는 Monaco 필터보다 느슨하게 둔다 —
 * 여기서 떨어진 것은 Monaco 가 살릴 수 없지만, 여기서 붙은 것은 Monaco 가 다시 거른다.
 */
class Collector {
  private readonly needle: string;
  private readonly jamo: boolean;
  private readonly items: Collected[] = [];
  private readonly seen = new Set<string>();
  truncated = false;

  constructor(needle: string) {
    this.needle = (needle || '').toLowerCase();
    this.jamo = JAMO_ONLY.test(needle || '');
  }

  add(entry: Entry | TableEntry | ColumnEntry, rank: number, overrides: Overrides = {}): void {
    const score = matchScore(entry, this.needle, this.jamo);
    if (score === 0) return;
    const identity = `${entry.kind}\x00${entry.name}\x00${overrides.description || ''}\x00${overrides.insert || ''}`;
    if (this.seen.has(identity)) return;
    this.seen.add(identity);
    this.items.push({ entry: entry as Entry, rank, score, overrides });
  }

  addAll(entries: Entry[], rank: number): void {
    entries.forEach((e) => this.add(e, rank));
  }

  toItems(monaco: SqlMonaco, range: unknown, catalog: Catalog | null, ctx: AnalyzedContext): CompletionItem[] {
    let chosen = this.items;
    if (chosen.length > MAX_ITEMS) {
      chosen = [...chosen].sort((a, b) => a.rank - b.rank || b.score - a.score
        || a.entry.name.length - b.entry.name.length).slice(0, MAX_ITEMS);
      this.truncated = true;
    }
    const quote = ctx.word.quote || '';
    // `x.` 뒤는 한정자를 이미 쓴 자리다 — 테이블을 다시 경로로 넣지 않는다.
    const place: Place = { inPath: !!ctx.word.inPath, closePath: ctx.word.closePath || '',
      qualify: ctx.kind !== 'member' };
    return chosen.map(({ entry, rank, score, overrides }) =>
      toCompletionItem(monaco, entry, { rank, score, overrides, range, quote, catalog, place }));
  }
}

function matchScore(entry: { keys: string[]; chosung: string[] }, needle: string, jamo: boolean): number {
  if (!needle) return 1;
  const keys = jamo ? entry.chosung : entry.keys;
  let best = 0;
  for (const key of keys) {
    if (!key) continue;
    if (key.startsWith(needle)) return 3;
    const at = key.indexOf(needle);
    if (at > 0) best = Math.max(best, /[\s_.$#-]/.test(key[at - 1]) ? 2 : 1);
  }
  return best;
}

const KIND: Record<Entry['kind'], string> = {
  table: 'Class', cte: 'Module', column: 'Field', alias: 'Variable', keyword: 'Keyword',
  function: 'Function', code: 'EnumMember', join: 'Reference', condition: 'Snippet',
};

function toCompletionItem(monaco: SqlMonaco, entry: Entry, { rank, score, overrides, range, quote, catalog, place }: {
  rank: number; score: number; overrides: Overrides; range: unknown; quote: string; catalog: Catalog | null; place: Place;
}): CompletionItem {
  const kinds = monaco.languages.CompletionItemKind;
  const item: CompletionItem = {
    label: { label: entry.name },
    kind: kinds[KIND[entry.kind]] ?? kinds.Text,
    insertText: overrides.insert ?? insertOf(entry, quote, catalog, place),
    filterText: quote + entry.filterText,
    sortText: `${rank}${3 - score}${entry.name.toLowerCase()}`,
    range,
  };
  switch (entry.kind) {
    case 'table': {
      const model = entry.models![0];
      item.label.detail = model && model.name !== entry.name ? `  ${model.name}` : '';
      item.label.description = commentLine(entry.comment) || (entry.type || '').toLowerCase();
      item.quviDoc = () => tableDoc(entry);
      break;
    }
    case 'join':
      item.label.detail = `  ON ${entry.joinText}`;
      item.label.description = t('chat_db.completion.withJoin');
      item.quviDoc = () => joinDoc(entry.joinText!, entry.joinDescription);
      break;
    case 'condition':
      item.label.description = entry.origin;
      item.quviDoc = () => joinDoc(entry.name, entry.joinDescription);
      break;
    case 'column': {
      const label = entry.labels?.[0];
      const title = label?.label || (label?.name !== entry.name ? label?.name : '');
      item.label.detail = title ? `  ${title}` : (entry.comment ? `  ${commentLine(entry.comment)}` : '');
      item.label.description = [overrides.description, entry.type?.toLowerCase()].filter(Boolean).join(' · ');
      item.quviDoc = () => columnDoc(entry, overrides.description);
      break;
    }
    case 'code': {
      const values = entry.values || [];
      item.label.detail = values.length > 0 ? `  ${values.join(', ')}` : '';
      item.label.description = entry.column;
      break;
    }
    case 'alias':
      item.label.description = entry.outer ? t('chat_db.completion.outerQuery') : t('chat_db.completion.table');
      break;
    case 'cte':
      item.label.description = 'WITH';
      break;
    case 'function':
      if (!NO_ARG_FUNCTIONS.has(entry.name)) {
        item.insertText = `${entry.name}($0)`;
        item.insertTextRules = monaco.languages.CompletionItemInsertTextRule.InsertAsSnippet;
      }
      break;
    default:
      break;
  }
  return item;
}

function insertOf(entry: Entry, quote: string, catalog: Catalog | null, place: Place): string {
  if (entry.kind === 'keyword' || entry.kind === 'function' || entry.kind === 'condition') return entry.name;
  if (entry.kind === 'alias' || entry.kind === 'cte') return entry.name;
  // 백틱 경로 안의 한 조각 — 따옴표는 경로가 이미 갖고 있다.
  if (place.inPath) return `${entry.name}${place.closePath}`;
  const path = entry.kind === 'table' && place.qualify ? bigQueryPath(entry, catalog) : null;
  if (path) return path;
  // 사용자가 따옴표를 열고 치던 중이면 그 따옴표를 닫아 준다.
  if (quote) {
    const close = quote === '[' ? ']' : quote;
    return `${quote}${entry.name}${close}`;
  }
  return quoteIdent(entry.name, catalog?.dbType);
}

/**
 * BigQuery 에서 소스의 기본 dataset 밖의 테이블이면 `` `dataset.table` `` — 맨 이름은 기본 dataset 에서만
 * 풀린다. 기본 dataset 안이거나 BigQuery 가 아니면 null(맨 이름을 쓴다).
 */
function bigQueryPath(table: { name: string; schema?: string | null }, catalog: Catalog | null): string | null {
  if (catalog?.dbType !== 'BIGQUERY' || !table.schema) return null;
  if (catalog.schema && table.schema.toLowerCase() === catalog.schema.toLowerCase()) return null;
  return `\`${table.schema}.${table.name}\``;
}

/**
 * 방언이 이름을 접는 방향과 다른 철자면 인용한다 — PostgreSQL 에서 `Orders` 를 그대로 쓰면 `orders` 로
 * 읽혀 없는 테이블이 된다. 접히지 않는 이름은 그대로 둔다(인용이 붙으면 사람이 고쳐 쓰기 번거롭다).
 */
export function quoteIdent(name: string, dbType: string | null | undefined): string {
  const simple = /^[A-Za-z_][A-Za-z0-9_$#]*$/.test(name);
  let needs = !simple;
  if (simple && LOWER_FOLD.has(dbType ?? '')) needs = name !== name.toLowerCase();
  if (simple && UPPER_FOLD.has(dbType ?? '')) needs = name !== name.toUpperCase();
  // 한글 이름은 대부분의 방언이 인용 없이 받는다(Semantic Layer 이름도 그렇게 쓰인다).
  if (!simple && /^[\p{L}_][\p{L}\p{N}_]*$/u.test(name)) needs = false;
  // SOQL 에는 인용 식별자가 없다.
  if (!needs || dbType === 'SYBASE' || dbType === 'SALESFORCE') return name;
  if (BACKTICK.has(dbType ?? '')) return `\`${name}\``;
  if (dbType === 'MSSQL') return `[${name}]`;
  return `"${name.replace(/"/g, '""')}"`;
}

function rangeOf(monaco: SqlMonaco, model: MonacoTextModel, word: Word, position: MonacoPosition) {
  const start = model.getPositionAt(word.start);
  const end = word.end > word.start ? model.getPositionAt(word.end) : position;
  return {
    insert: new monaco.Range(start.lineNumber, start.column, position.lineNumber, position.column),
    replace: new monaco.Range(start.lineNumber, start.column, end.lineNumber, end.column),
  };
}

function commentLine(comment: string | null | undefined): string {
  return comment ? comment.split(/\r?\n/)[0].slice(0, 60) : '';
}

function md(text: unknown): string {
  return String(text ?? '').replace(/[\\`*_{}[\]()#+\-.!|<>]/g, '\\$&');
}

// 머리는 DB 의 이름이다(web_quvi 가 물리 이름을 머리에, Semantic Layer 이름을 그 아래 둔 것과 같은 자리) — 이름과 같으면 이름.
function tableDoc(table: { name: string; schema?: string | null; physical?: string; models?: TableEntry['models'];
  comment?: string }): string {
  const lines = [`**${md(table.physical || (table.schema ? `${table.schema}.${table.name}` : table.name))}**`];
  (table.models || []).forEach((m) => {
    lines.push(`Semantic Layer: ${md(m.name)}`);
    if (m.description) lines.push(md(m.description));
  });
  if (table.comment) lines.push(md(table.comment));
  return lines.join('\n\n');
}

function columnDoc(column: Entry | ColumnEntry, owner: string | null | undefined): string {
  const name = column.physical || column.name;
  const head = `**${md(owner ? `${owner}.${name}` : name)}**${column.type ? ` \`${column.type}\`` : ''}`;
  const lines = [head];
  for (const label of column.labels || []) {
    const title = [label.label, label.name].filter(Boolean).filter((v, i, a) => a.indexOf(v) === i).join(' · ');
    if (title) lines.push(`Semantic Layer: ${md(title)}`);
    if (label.description) lines.push(md(label.description));
  }
  if (column.comment) lines.push(md(column.comment));
  if (column.code) lines.push(t('chat_db.completion.codeMapped'));
  return lines.join('\n\n');
}

function joinDoc(text: string, description: string | undefined): string {
  return [`\`${text.replace(/`/g, '')}\``, description ? md(description) : ''].filter(Boolean).join('\n\n');
}

/**
 * 커서 아래 이름의 설명 — 받아 둔 것만으로 답한다. hover 때문에 서버에 가지 않는다.
 */
function hover(model: MonacoTextModel, position: MonacoPosition) {
  const catalog = SqlCatalog.peek(sourceOf(model));
  if (!catalog) return null;
  const word = model.getWordAtPosition(position);
  if (!word) return null;

  const lineText = model.getLineContent(position.lineNumber);
  const before = lineText.slice(0, word.startColumn - 1);
  const qualifierMatch = /([\p{L}_][\p{L}\p{N}_$#]*)["`\]]?\s*\.\s*["`[]?$/u.exec(before);
  const endOffset = model.getOffsetAt({ lineNumber: position.lineNumber, column: word.endColumn });
  const ctx = analyze(model.getValue(), endOffset, dialectOptions(catalog?.dbType));
  const range = { startLineNumber: position.lineNumber, startColumn: word.startColumn,
    endLineNumber: position.lineNumber, endColumn: word.endColumn };
  const lower = word.word.toLowerCase();
  const scope = new Scope(catalog, { ...ctx, kind: ctx.kind === 'none' ? 'keyword' : ctx.kind,
    word: ctx.word || { start: 0, end: 0, needle: '', quote: '' },
    refs: ctx.refs || [], outerRefs: ctx.outerRefs || [], ctes: ctx.ctes || [] });

  if (qualifierMatch) {
    const ref = scope.findRef(qualifierMatch[1]);
    // `schema.table`·BigQuery `` `dataset.table` `` 의 테이블 쪽.
    if (!ref && catalog.isSchema(qualifierMatch[1])) {
      const qualified = catalog.resolveTable(word.word, qualifierMatch[1]);
      return qualified ? { range, contents: [{ value: tableDoc(qualified) }] } : null;
    }
    const columns = ref ? scope.columnsOf(ref)
      : (catalog.columnsOf(catalog.resolveTable(qualifierMatch[1]) || { name: '', schema: null }) || []);
    const column = columns.find((c) => c.lower === lower);
    return column ? { range, contents: [{ value: columnDoc(column, qualifierMatch[1]) }] } : null;
  }

  const table = catalog.resolveTable(word.word);
  if (table?.models) return { range, contents: [{ value: tableDoc(table) }] };

  for (const ref of [...(ctx.refs || []), ...(ctx.outerRefs || [])]) {
    const column = scope.columnsOf(ref).find((c) => c.lower === lower);
    if (column) return { range, contents: [{ value: columnDoc(column, scope.nameOf(ref)) }] };
  }
  return null;
}
