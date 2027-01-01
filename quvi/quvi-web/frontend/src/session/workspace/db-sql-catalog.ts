// web_quvi chat-js/chat/db-sql-catalog.js 를 옮긴 것. 재료는 web_quvi 의 `/api/db-browse/completion-*` 대신 대화의 quvi-data 에서 온다 —
// 테이블은 ListTables, 컬럼·조인·방언은 GetTableSchema, 코드는 RetrieveCodeMapping. Access Rule 이 걸린 테이블의 컬럼은 ShapedColumns 로
// 좁힌다. quvi-data 의 이름은 Semantic Layer 이름이고 DB 의 이름은 GetTableSchema 가 `physical` 로 따로 알린다 — 그래서 후보 이름은
// Semantic Layer 이름이고 physical 은 찾기 재료로만 든다.
/**
 * SqlCatalog — 자동완성이 읽는 소스별 메타데이터 캐시. <b>입력마다 서버에 가지 않는 것</b>이 이 모듈의
 * 존재 이유다: 소스 하나의 테이블 목록은 처음 한 번 받아 색인해 두고, 컬럼은 문장에 등장한 테이블만 묶어서
 * 한 번에 받는다(테이블이 수천 개인 소스에서 전부 받으면 편집기를 여는 순간이 붙잡힌다).
 *
 * 무엇이 후보로 보일지는 quvi-data 가 정한다 — 테이블·컬럼은 지금 보는 사람에게 보이는 것만 온다. 여기서
 * 카탈로그를 따로 긁어 보태면 그 경계가 무너진다.
 *
 * 색인은 받는 시점에 한 번 만든다(소문자 이름·physical 이름·설명·한글 초성). 후보를 고르는 쪽은 그 값을
 * 읽기만 하므로 입력 한 번의 비용이 스키마 크기에 비례해 늘지 않는다.
 */

import { dataLookup } from './data-api';
import { tokenize, dialectOptions, type TokenizeOptions, type Token } from './db-sql-context';
import { ChatState } from './state';
import { ROLE } from './tool-roles';

/** 받아 둔 카탈로그를 믿는 시간. 지나면 쓰던 것은 그대로 쓰고 뒤에서 새로 받는다. */
const CATALOG_TTL_MS = 10 * 60 * 1000;
/** GetTableSchema 한 번에 묻는 테이블 수 — web_quvi 서버의 상한(MAX_COMPLETION_TABLES)과 같게 둔다. */
const COLUMN_BATCH = 20;
const CODE_TTL_MS = 5 * 60 * 1000;
/** 앞글자로 코드를 찾을 때 받는 후보 수 — RetrieveCodeMapping `topK` 의 최대. 이만큼 왔으면 더 있을 수 있다. */
const CODE_CANDIDATES = 50;
/** 숫자로 보는 컬럼 타입 — Semantic Layer 의 정규화 타입이다(web_quvi 서버의 숫자 판정과 같은 두 값). */
const NUMERIC_TYPES = new Set(['integer', 'number']);

const CHOSUNG = 'ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ';

/** GetTableSchema 의 `dialect`(quvi `DbType` 의 표시 이름) → `DbType` 이름. {@link dialectOptions} 와 인용 규칙이 이 이름을 읽는다. */
const DB_TYPE_BY_DIALECT: Record<string, string> = {
  postgresql: 'POSTGRESQL',
  'microsoft sql server': 'MSSQL',
  oracle: 'ORACLE',
  mysql: 'MYSQL',
  'google bigquery': 'BIGQUERY',
  'ibm db2': 'DB2',
  mariadb: 'MARIA',
  'amazon redshift': 'REDSHIFT',
  snowflake: 'SNOWFLAKE',
  'databricks spark sql': 'DATABRICKS',
  'sybase ase (sap adaptive server enterprise)': 'SYBASE',
  'sap iq (sql anywhere dialect)': 'SAP_IQ',
  tibero: 'TIBERO',
  clickhouse: 'CLICKHOUSE',
  duckdb: 'DUCKDB',
  cubrid: 'CUBRID',
  sqlite: 'SQLITE',
  'salesforce soql': 'SALESFORCE',
};
const DB_TYPES = new Set(Object.values(DB_TYPE_BY_DIALECT));

export function dbTypeOfDialect(dialect: unknown): string {
  if (typeof dialect !== 'string' || !dialect.trim()) return '';
  const name = dialect.trim();
  return DB_TYPE_BY_DIALECT[name.toLowerCase()] || (DB_TYPES.has(name.toUpperCase()) ? name.toUpperCase() : '');
}

/** 한글 음절의 초성만 이어 붙인다 — `ㅁㅊ` 로 `매출` 을 찾게 한다. 한글이 없으면 빈 문자열. */
export function chosungOf(text: string | null | undefined): string {
  if (!text) return '';
  let out = '';
  for (let i = 0; i < text.length; i++) {
    const code = text.charCodeAt(i);
    if (code >= 0xAC00 && code <= 0xD7A3) out += CHOSUNG[Math.floor((code - 0xAC00) / 588)];
  }
  return out;
}

export interface Searchable {
  keys: string[];
  chosung: string[];
  filterText: string;
}

/** Semantic Layer 의 테이블 하나 — `table`·`schema` 는 DB 의 이름이고 GetTableSchema 가 알려 주기 전에는 이름과 같다. */
export interface SemanticModel {
  name: string;
  table: string;
  schema: string | null;
  description: string;
}

/** 컬럼의 Semantic Layer 이름표. `schema` 키는 그 테이블의 DB 스키마를 알 때만 있다. */
export interface Label {
  table: string;
  schema?: string | null;
  column: string;
  name: string;
  label: string | null;
  description: string;
}

export interface TableEntry extends Searchable {
  kind: 'table';
  name: string;
  lower: string;
  schema: string | null;
  type?: string;
  comment: string;
  models: SemanticModel[];
  /** DB 의 이름(`schema.table` 일 수 있다) — GetTableSchema 가 이름과 다르다고 알린 것만. */
  physical?: string;
}

export interface ColumnEntry extends Searchable {
  kind: 'column';
  name: string;
  lower: string;
  type: string;
  comment: string;
  table: { name: string };
  labels: Label[];
  code: boolean;
  numeric?: boolean;
  physical?: string;
}

export interface Code {
  name: string;
  values: string[];
}

export interface CodeList {
  codes: Code[];
  truncated: boolean;
}

export interface ParsedJoin {
  expr: string;
  description: string;
  predStart: number;
  predEnd: number;
  qualifiers: { name: string; start: number; end: number }[];
  tables: string[];
}

/** 문장에 쓰인 테이블 이름 — 카탈로그의 테이블이거나 `schema.name` 으로 한정해 쓴 목록 밖의 이름. */
export type TableRef = Pick<TableEntry, 'name' | 'schema'> & Partial<TableEntry>;

interface ListedTable {
  name?: string;
  description?: string;
}

interface SchemaColumn {
  name?: string;
  physical?: string;
  type?: string;
  description?: string;
  label?: string;
}

interface SchemaTable {
  name?: string;
  physical?: string;
  description?: string;
  columns?: SchemaColumn[];
}

interface SchemaGroup {
  dialect?: string;
  tables?: SchemaTable[];
  joins?: { name?: string; expr?: string; description?: string }[];
}

interface ShapedTable {
  name?: string;
  accessApplied?: boolean;
  columns?: string[];
}

interface CodeRow {
  name?: string;
  codeValues?: string[];
}

/**
 * 후보 하나의 찾기 재료. `keys` 는 소문자 문자열들이고 `filterText` 는 Monaco 가 자기 필터에 쓰는 한
 * 줄이다 — 둘이 같은 재료여야 여기서 고른 후보를 Monaco 가 다시 걸러내지 않는다.
 */
function searchable<T extends object>(entry: T, texts: (string | null | undefined)[]): T & Searchable {
  const keys: string[] = [];
  const chosungs: string[] = [];
  for (const text of texts) {
    if (!text) continue;
    keys.push(text.toLowerCase());
    const c = chosungOf(text);
    if (c) chosungs.push(c);
  }
  return Object.assign(entry, { keys, chosung: chosungs, filterText: [...keys, ...chosungs].join(' ') });
}

/** 코멘트는 첫 줄의 앞부분만 찾기 재료로 쓴다 — 긴 설명 전체가 걸리면 무관한 후보가 섞인다. */
function commentHead(comment: string | null | undefined): string {
  if (!comment) return '';
  return comment.split(/\r?\n/)[0].slice(0, 40);
}

interface Slot {
  value: Catalog | null;
  fetchedAt: number;
  refreshing: Promise<void> | null;
  promise?: Promise<Catalog | null> | null;
}

const catalogs = new Map<string, Slot>();

// 대화마다 붙은 quvi-data 가 다를 수 있어(Universe) 대화까지 열쇠에 넣는다 — 다른 대화의 테이블이 후보로 서면 안 된다.
function keyOf(sessionId: string, sourceId: number | string | null | undefined): string {
  return `${sessionId}\x00${sourceId == null ? 'default' : String(sourceId)}`;
}

export const SqlCatalog = {
  /** 이미 받아 둔 것만 — 기다리지 않는다(hover 처럼 없으면 그냥 안 띄우는 자리). 지금 대화가 없으면 null. */
  peek(sourceId: number | string | null | undefined): Catalog | null {
    const sessionId = ChatState.currentSessionId;
    if (!sessionId) return null;
    return catalogs.get(keyOf(sessionId, sourceId))?.value || null;
  },

  /**
   * 받아 둔 것이 있으면 그것을 즉시 돌려주고, 오래됐으면 뒤에서 새로 받는다. 실패는 null 이다 —
   * 자동완성이 안 뜨는 것으로 편집이 막히면 안 된다. 지금 대화가 없으면(아직 id 가 없는 새 대화) 물을 quvi-data 가 없어 null.
   */
  load(sourceId: number | string | null | undefined): Promise<Catalog | null> {
    const sessionId = ChatState.currentSessionId;
    if (!sessionId) return Promise.resolve(null);
    const key = keyOf(sessionId, sourceId);
    // 다른 대화로 옮겨 왔으면 앞 대화의 것은 버린다 — 돌아가면 다시 받는다(목록 한 번이라 싸다).
    for (const other of catalogs.keys()) {
      if (!other.startsWith(`${sessionId}\x00`)) catalogs.delete(other);
    }
    let slot = catalogs.get(key);
    if (slot?.value && Date.now() - slot.fetchedAt > CATALOG_TTL_MS && !slot.refreshing) {
      const current = slot;
      current.refreshing = fetchCatalog(sessionId, sourceId).then((value) => {
        if (value) Object.assign(current, { value, fetchedAt: Date.now() });
      }).finally(() => { current.refreshing = null; });
    }
    if (slot?.value) return Promise.resolve(slot.value);
    if (slot?.promise) return slot.promise;
    const created: Slot = { value: null, fetchedAt: 0, refreshing: null };
    slot = created;
    created.promise = fetchCatalog(sessionId, sourceId).then((value) => {
      if (value) Object.assign(created, { value, fetchedAt: Date.now() });
      else catalogs.delete(key); // 다음 요청이 다시 시도하게
      created.promise = null;
      return value;
    });
    catalogs.set(key, created);
    return created.promise;
  },
};

/** quvi-data 의 거절(`{success:false, …}`)은 던지지 않고 그대로 온다 — 기대한 칸이 없으면 실패로 읽는다. */
function refusal(answer: unknown): Error {
  return new Error(typeof answer === 'object' && answer ? JSON.stringify(answer).slice(0, 300) : String(answer));
}

async function fetchCatalog(sessionId: string, sourceId: number | string | null | undefined): Promise<Catalog | null> {
  try {
    // Code Mapping 을 못 읽어도 테이블·컬럼 후보는 선다 — 코드 후보만 빠진다.
    const [listed, mapped] = await Promise.all([
      dataLookup(sessionId, ROLE.listTables),
      dataLookup(sessionId, ROLE.codeMapping).catch((error: unknown) => {
        console.warn('Could not fetch the Code Mapping list:', error);
        return null;
      }),
    ]);
    const tables = (listed as { tables?: unknown } | null)?.tables;
    if (!Array.isArray(tables)) throw refusal(listed);
    const mappings = (mapped as { mappings?: unknown } | null)?.mappings;
    const hints = Array.isArray(mappings)
      ? mappings.map((m: { columnHint?: unknown }) => m?.columnHint).filter((h): h is string => typeof h === 'string' && h !== '')
      : [];
    return new Catalog(sessionId, sourceId, tables as ListedTable[], hints);
  } catch (error) {
    console.warn('Could not fetch the autocomplete catalog:', error);
    return null;
  }
}

export class Catalog {
  readonly sessionId: string;
  readonly sourceId: number | string | null | undefined;
  /** 첫 GetTableSchema 답의 `dialect` 로 선다 — 그 전에는 모른다(빈 문자열). */
  dbType = '';
  /** quvi-data 는 기본 스키마를 알리지 않는다 — 문장의 이름은 quvi-data 가 실행 전에 스키마까지 풀어 준다. */
  readonly schema: string | null = null;

  /** lower table → 그 이름의 Model 전부. Semantic Layer 이름과 DB 이름 양쪽으로 든다 — 가르는 것은 {@link modelsAt}. */
  readonly modelsByTable = new Map<string, SemanticModel[]>();
  readonly tables: TableEntry[] = [];
  readonly tableByLower = new Map<string, TableEntry>();
  /** DB 테이블 이름(스키마 뺀 것, 소문자) → 그 테이블을 가리키는 Semantic Layer 테이블. */
  readonly physicalByLower = new Map<string, TableEntry[]>();
  readonly labels = new Map<string, Label[]>();
  joins: ParsedJoin[] = [];
  private readonly joinExprs = new Set<string>();
  /** lower 컬럼 이름 → 그 컬럼의 Code Mapping `columnHint`. DB 컬럼 이름으로 등록되므로 Semantic Layer 이름은 컬럼을 받을 때 잇는다. */
  readonly codeColumns = new Map<string, string>();

  /** lower table → 컬럼 후보 배열. 빈 배열도 답이다(없는 테이블·막힌 테이블) — 다시 묻지 않는다. */
  readonly columns = new Map<string, ColumnEntry[]>();
  readonly pending = new Map<string, Promise<void>>();
  readonly codeCache = new Map<string, { value: CodeList; at: number }>();

  constructor(sessionId: string, requestedSourceId: number | string | null | undefined, listed: ListedTable[],
    columnHints: string[]) {
    this.sessionId = sessionId;
    this.sourceId = requestedSourceId;
    for (const t of listed) {
      if (!t?.name) continue;
      this.addTable(t.name, t.description || '');
    }
    for (const hint of columnHints) this.codeColumns.set(hint.toLowerCase(), hint);
  }

  private addTable(name: string, description: string): TableEntry {
    const lower = name.toLowerCase();
    const model: SemanticModel = { name, table: name, schema: null, description: '' };
    const entry = searchable({
      kind: 'table' as const, name, lower, schema: null, type: '', comment: description, models: [model],
    } as Omit<TableEntry, keyof Searchable>, [name, commentHead(description)]);
    this.tables.push(entry);
    if (!this.tableByLower.has(lower)) this.tableByLower.set(lower, entry);
    this.addModel(lower, model);
    return entry;
  }

  private addModel(lowerTable: string, model: SemanticModel): void {
    const list = this.modelsByTable.get(lowerTable) || [];
    if (!list.includes(model)) list.push(model);
    this.modelsByTable.set(lowerTable, list);
  }

  private addLabel(table: string, column: string, label: Label): void {
    const key = labelKey(table, column);
    const list = this.labels.get(key) || [];
    if (!list.includes(label)) list.push(label);
    this.labels.set(key, list);
  }

  /**
   * GetTableSchema 답 하나를 색인에 넣는다 — DB 이름, 컬럼 라벨, 조인, 방언. 답은 묶음 하나(`tables`)이거나 여럿(`groups`)이다.
   *
   * @return 답의 테이블 — Semantic Layer 이름·physical 이름(스키마 붙은 것과 뺀 것) 어느 쪽 소문자로도 찾는다
   */
  private ingest(answer: unknown): Map<string, { entry: TableEntry; table: SchemaTable }> {
    const body = answer as (SchemaGroup & { groups?: SchemaGroup[] }) | null;
    const groups = Array.isArray(body?.groups) ? body.groups : Array.isArray(body?.tables) ? [body as SchemaGroup] : null;
    if (!groups) throw refusal(answer);
    const found = new Map<string, { entry: TableEntry; table: SchemaTable }>();
    for (const group of groups) {
      const dbType = dbTypeOfDialect(group?.dialect);
      if (dbType && !this.dbType) this.dbType = dbType;
      for (const table of group?.tables || []) {
        if (!table?.name) continue;
        const entry = this.place(table);
        const hit = { entry, table };
        found.set(table.name.toLowerCase(), hit);
        if (table.physical) {
          const physical = table.physical.toLowerCase();
          if (!found.has(physical)) found.set(physical, hit);
          const bare = physical.slice(physical.lastIndexOf('.') + 1);
          if (!found.has(bare)) found.set(bare, hit);
        }
      }
      // 조인 원문의 한정자는 Semantic Layer 이름일 수도, DB 이름일 수도 있다 — 받을 때 한 번 풀고, 새 이름이 들 때마다 다시 푼다.
      for (const join of group?.joins || []) {
        if (!join?.expr || this.joinExprs.has(join.expr)) continue;
        this.joinExprs.add(join.expr);
        const parsed = parseJoin({ expr: join.expr, description: join.name || join.description || '' },
          dialectOptions(dbType || this.dbType));
        if (parsed) this.joins.push(parsed);
      }
    }
    for (const join of this.joins) {
      join.tables = join.qualifiers.map((q) => this.resolveTable(q.name)?.lower || q.name.toLowerCase());
    }
    return found;
  }

  /** 답의 테이블을 목록의 것에 잇는다 — DB 이름을 찾기 재료와 이름 풀이에 더하고, 컬럼 라벨과 코드 컬럼을 단다. */
  private place(table: SchemaTable): TableEntry {
    const name = table.name!;
    const entry = this.tableByLower.get(name.toLowerCase()) ?? this.addTable(name, table.description || '');
    if (!entry.comment && table.description) entry.comment = table.description;
    const model = entry.models[0];
    if (table.physical && !entry.physical) {
      const dot = table.physical.lastIndexOf('.');
      entry.physical = table.physical;
      model.table = dot < 0 ? table.physical : table.physical.slice(dot + 1);
      model.schema = dot < 0 ? null : table.physical.slice(0, dot);
      const bare = model.table.toLowerCase();
      this.addModel(bare, model);
      const listed = this.physicalByLower.get(bare) || [];
      if (!listed.includes(entry)) listed.push(entry);
      this.physicalByLower.set(bare, listed);
      searchable(entry, [entry.name, table.physical, commentHead(entry.comment)]);
    }
    for (const column of table.columns || []) {
      if (!column?.name) continue;
      const physical = column.physical || column.name;
      const label: Label = {
        table: model.table, column: physical, name: column.name, label: column.label || null, description: '',
      };
      // 스키마를 모르는 라벨은 `schema` 키를 싣지 않는다 — 같은 이름의 DB 테이블이 둘일 때 {@link labelsOf} 가 아무것도 고르지 않게.
      if (model.schema != null) label.schema = model.schema;
      this.addLabel(entry.name, column.name, label);
      this.addLabel(entry.name, physical, label);
      this.addLabel(model.table, physical, label);
      const hint = this.codeColumns.get(physical.toLowerCase());
      if (hint && !this.codeColumns.has(column.name.toLowerCase())) this.codeColumns.set(column.name.toLowerCase(), hint);
    }
    return entry;
  }

  /** 문장에 쓴 이름 → 카탈로그의 테이블. Semantic Layer 이름이 먼저고, 아니면 DB 이름(physical)으로 찾는다. */
  resolveTable(name: string | null | undefined, schema: string | null = null): TableEntry | null {
    if (!name) return null;
    const lower = name.toLowerCase();
    const table = this.tableByLower.get(lower);
    const at = (t: TableEntry) => t.models[0]?.schema || t.schema;
    if (table && (!schema || !at(table) || at(table)!.toLowerCase() === schema.toLowerCase())) {
      return table;
    }
    // 스키마를 한정해 쓴 이름은 그 스키마의 테이블이다 — 다른 스키마의 같은 이름 테이블로 풀지 않는다.
    const listed = (this.physicalByLower.get(lower) || [])
      .find((t) => !schema || !at(t) || at(t)!.toLowerCase() === schema.toLowerCase());
    if (listed) return listed;
    // 목록은 지금 보는 사람에게 보이는 테이블이다 — 다른 스키마를 한정해 쓴 이름은 목록에 없어도 그대로 묻는다.
    return schema ? searchable({ kind: 'table' as const, name, lower, schema, comment: '',
      models: this.modelsAt(lower, schema) } as Omit<TableEntry, keyof Searchable>, []) : null;
  }

  /** 그 스키마(null 이면 소스의 기본 스키마)에 있는 그 테이블의 Model. */
  modelsAt(lowerTable: string, schema: string | null | undefined): SemanticModel[] {
    return (this.modelsByTable.get(lowerTable) || []).filter((m) => sameSchema(m.schema, schema, this.schema));
  }

  isSchema(name: string | null | undefined): boolean {
    const lower = name?.toLowerCase();
    return !!lower && this.tables.some((t) => t.schema && t.schema.toLowerCase() === lower);
  }

  /**
   * 라벨은 컬럼을 받은 테이블에만 있다(quvi-data 가 컬럼과 함께 알린다) — 먼저 {@link ensureColumns} 를 기다린다.
   *
   * @param schema 그 테이블의 스키마. null 이면 소스의 기본 스키마다.
   * @return 그 자리의 Model 이 그 컬럼에 붙인 라벨. 어느 Model 의 것인지 가를 수 없으면 빈 배열이다.
   */
  labelsOf(table: string, column: string, schema: string | null = null): Label[] {
    const list = this.labels.get(labelKey(table, column)) || [];
    if (!list.length) return list;
    const lower = table.toLowerCase();
    if (!this.modelsAt(lower, schema).length) return [];
    if ((this.modelsByTable.get(lower) || []).length === 1) return list;
    // 같은 이름의 테이블이 여러 스키마에서 Model 이 되었다. 라벨이 제 스키마를 싣고 오지 않으면 한 Model 의
    // 라벨을 다른 스키마의 같은 이름 테이블에 붙이게 되므로 아무것도 고르지 않는다.
    if (!list.every((l) => 'schema' in l)) return [];
    const hits = list.filter((l) => sameSchema(l.schema, schema, this.schema));
    const spots = new Set(hits.map((l) => (l.schema || this.schema || '').toLowerCase()));
    return spots.size <= 1 ? hits : [];
  }

  columnsOf(table: TableRef): ColumnEntry[] | undefined {
    return this.columns.get(cacheKey(table));
  }

  hasPending(tables: TableRef[]): boolean {
    return tables.some((t) => this.pending.has(cacheKey(t)));
  }

  /** 아직 없는 테이블의 컬럼을 묶어서 받는다. 이미 오가는 것은 다시 보내지 않는다. */
  ensureColumns(tables: (TableRef | null | undefined)[]): Promise<void[]> {
    const waits: Promise<void>[] = [];
    const bySchema = new Map<string, TableRef[]>();
    for (const table of tables) {
      if (!table) continue;
      const key = cacheKey(table);
      if (this.columns.has(key)) continue;
      if (this.pending.has(key)) {
        waits.push(this.pending.get(key)!);
        continue;
      }
      const schema = table.schema || this.schema || '';
      const list = bySchema.get(schema) || [];
      if (!list.some((t) => cacheKey(t) === key)) list.push(table);
      bySchema.set(schema, list);
    }
    for (const list of bySchema.values()) {
      for (let i = 0; i < list.length; i += COLUMN_BATCH) {
        const batch = list.slice(i, i + COLUMN_BATCH);
        const request = this.fetchColumns(batch);
        batch.forEach((t) => this.pending.set(cacheKey(t), request));
        waits.push(request);
      }
    }
    return Promise.all(waits);
  }

  private async fetchColumns(batch: TableRef[]): Promise<void> {
    try {
      const answer = await dataLookup(this.sessionId, ROLE.tableSchema, { tables: batch.map(requestName) });
      const found = this.ingest(answer);
      const shown = await this.shownColumns([...new Set([...found.values()].map((hit) => hit.table))]);
      for (const table of batch) {
        const got = found.get(requestName(table).toLowerCase()) ?? found.get(table.lower || table.name.toLowerCase());
        if (!got) {
          this.columns.set(cacheKey(table), []);
          continue;
        }
        const columns = (shown.get(got.table) || []).map((c) => this.columnEntry(got.entry, c));
        this.columns.set(cacheKey(table), columns);
        this.columns.set(cacheKey(got.entry), columns);
      }
    } catch (error) {
      // 실패는 캐시하지 않는다 — 일시 오류로 그 테이블의 후보가 session 내내 사라지면 안 된다.
      console.warn('Could not fetch autocomplete columns:', error);
    } finally {
      batch.forEach((t) => this.pending.delete(cacheKey(t)));
    }
  }

  /**
   * 테이블마다 후보로 낼 컬럼. GetTableSchema 는 보이는 목록을 확실히 알 때만 좁힌다 — Access Rule 이 걸린 테이블은 결과 헤더에 있는
   * 컬럼만 남기고, 헤더를 모르면 비운다. 이 물음이 실패하면 던진다(카탈로그로 물러서지 않는다).
   */
  private async shownColumns(tables: SchemaTable[]): Promise<Map<SchemaTable, SchemaColumn[]>> {
    const shown = new Map<SchemaTable, SchemaColumn[]>();
    if (!tables.length) return shown;
    const answer = await dataLookup(this.sessionId, ROLE.shapedColumns, { tables: tables.map((t) => t.name!) });
    const listed = (answer as { tables?: ShapedTable[] } | null)?.tables;
    if (!Array.isArray(listed)) throw refusal(answer);
    const byName = new Map(listed.map((t) => [t.name, t]));
    for (const table of tables) {
      const shaped = byName.get(table.name);
      const columns = (table.columns || []).filter((c) => c?.name);
      if (shaped?.accessApplied === false) {
        shown.set(table, columns);
        continue;
      }
      const header = new Set((shaped?.columns || []).map((c) => c.toLowerCase()));
      shown.set(table, columns.filter((c) => header.has((c.physical || c.name!).toLowerCase())));
    }
    return shown;
  }

  private columnEntry(table: TableEntry, column: SchemaColumn): ColumnEntry {
    const name = column.name!;
    const labels = this.labelsOf(table.name, name, table.schema);
    const names = labels.flatMap((l) => [l.label, l.name !== name ? l.name : null]).filter(Boolean);
    const type = column.type || '';
    return searchable({
      kind: 'column' as const, name, lower: name.toLowerCase(), type,
      comment: column.description || '', table, labels, physical: column.physical,
      code: this.isCodeColumn(name) || this.isCodeColumn(column.physical),
      // 숫자 판정은 Semantic Layer 의 정규화 타입으로 한다(결과 표와 같은 규칙) — 타입 이름을 훑으면 POINT·INTERVAL 이 숫자가 된다.
      numeric: NUMERIC_TYPES.has(type.toLowerCase()),
    }, [name, ...names, column.physical, commentHead(column.description)]);
  }

  /** 이름으로만 아는 컬럼(CTE·파생 테이블의 출력) — 타입도 설명도 없다. */
  virtualColumn(name: string, owner: { name: string }): ColumnEntry {
    return searchable({ kind: 'column' as const, name, lower: name.toLowerCase(), type: '', comment: '',
      table: owner, labels: [], code: this.isCodeColumn(name) }, [name]);
  }

  isCodeColumn(name: string | null | undefined): boolean {
    return !!name && this.codeColumns.has(name.toLowerCase());
  }

  /**
   * 코드 목록. 앞글자 없이 받은 목록이 잘리지 않았으면 그 뒤로는 서버에 묻지 않고 여기서 거른다.
   *
   * @return `{codes, truncated}` — 실패하면 빈 목록.
   */
  async codes(column: string, needle: string | null | undefined): Promise<CodeList> {
    const lower = column.toLowerCase();
    const typed = (needle || '').trim();
    const q = typed.toLowerCase();
    const full = this.codeCache.get(`${lower}\x00`);
    if (full && !full.value.truncated && Date.now() - full.at < CODE_TTL_MS) {
      return filterCodes(full.value, q);
    }
    const key = `${lower}\x00${q}`;
    const hit = this.codeCache.get(key);
    if (hit && Date.now() - hit.at < CODE_TTL_MS) return hit.value;
    try {
      const columnHint = this.codeColumns.get(lower) ?? column;
      // 앞글자가 있으면 이름이 닮은 순의 후보(`candidates`), 없으면 앞에서부터 상한까지(`entries`).
      const answer = await dataLookup(this.sessionId, ROLE.codeMapping,
        q ? { columnHint, query: typed, topK: CODE_CANDIDATES } : { columnHint }) as
        { entries?: CodeRow[]; candidates?: CodeRow[]; truncated?: boolean } | null;
      const rows = q ? answer?.candidates : answer?.entries;
      if (!Array.isArray(rows)) throw refusal(answer);
      const value: CodeList = {
        codes: rows.filter((r) => r?.name != null).map((r) => ({ name: String(r.name), values: r.codeValues || [] })),
        truncated: q ? rows.length >= CODE_CANDIDATES : !!answer?.truncated,
      };
      this.codeCache.set(key, { value, at: Date.now() });
      return value;
    } catch (error) {
      console.warn('Could not fetch the code list:', error);
      return { codes: [], truncated: false };
    }
  }

  /**
   * 정의된 조인 중 `target` 과 이미 선 테이블 사이에 걸리는 것을 문장에 쓸 글자로 만든다.
   *
   * @param bindings 테이블(소문자) → 문장에서 그 테이블을 부르는 이름(별칭 또는 쓴 이름).
   *        같은 테이블이 두 번 걸린 문장(자기 조인)은 어느 쪽인지 모르므로 호출자가 넣지 않는다.
   */
  joinConditions(targetLower: string, bindings: Map<string, string>): { text: string; description: string }[] {
    const out: { text: string; description: string }[] = [];
    for (const join of this.joins) {
      if (!join.tables.includes(targetLower) || !join.tables.some((t) => t !== targetLower)) continue;
      const text = renderJoin(join, bindings);
      if (text) out.push({ text, description: join.description });
    }
    return out;
  }

  /**
   * 이미 선 테이블과 조인이 정의된, 아직 안 선 테이블. 테이블 목록이 아니라 조인 목록을 돈다 —
   * 테이블이 수천 개여도 비용은 조인 수에 선형이다. 조인은 컬럼을 받은 테이블의 것만 안다(GetTableSchema 가 함께 알린다).
   *
   * @param nameOf 새로 붙을 테이블을 문장에 쓸 이름
   */
  joinPartners(bindings: Map<string, string>, nameOf: (t: TableEntry) => string):
    { table: TableEntry; text: string; description: string }[] {
    const out: { table: TableEntry; text: string; description: string }[] = [];
    for (const join of this.joins) {
      const others = [...new Set(join.tables.filter((t) => !bindings.has(t)))];
      if (others.length !== 1 || !join.tables.some((t) => bindings.has(t))) continue;
      const partner = this.tableByLower.get(others[0]);
      if (!partner) continue;
      const text = renderJoin(join, new Map(bindings).set(partner.lower, nameOf(partner)));
      if (text) out.push({ table: partner, text, description: join.description });
    }
    return out;
  }
}

/** 조인 원문의 한정자 자리를 문장의 이름으로 바꿔 끼운다. 못 채우는 자리가 있으면 null. */
function renderJoin(join: ParsedJoin, bindings: Map<string, string>): string | null {
  if (!join.tables.every((t) => bindings.has(t))) return null;
  let text = '';
  let cursor = join.predStart;
  join.qualifiers.forEach((q, i) => {
    text += join.expr.slice(cursor, q.start) + bindings.get(join.tables[i]);
    cursor = q.end;
  });
  text += join.expr.slice(cursor, join.predEnd);
  return text.replace(/\s+/g, ' ').trim();
}

/** 빈 스키마는 소스의 기본 스키마다. 기본 스키마도 모르면 빈 쪽은 어느 스키마와도 가를 수 없어 같다고 본다. */
function sameSchema(a: string | null | undefined, b: string | null | undefined, defaultSchema: string | null): boolean {
  const x = (a || defaultSchema || '').toLowerCase();
  const y = (b || defaultSchema || '').toLowerCase();
  return x === y || !x || !y;
}

function labelKey(table: string, column: string): string {
  return `${table.toLowerCase()}\x00${column.toLowerCase()}`;
}

function cacheKey(table: TableRef): string {
  return `${(table.schema || '').toLowerCase()}\x00${table.lower || table.name.toLowerCase()}`;
}

/** GetTableSchema 에 묻는 이름 — 목록 밖에서 스키마를 한정해 쓴 이름은 DB 이름(`schema.table`)으로 묻는다. */
function requestName(table: TableRef): string {
  return table.schema ? `${table.schema}.${table.name}` : table.name;
}

function filterCodes(value: CodeList, q: string): CodeList {
  if (!q) return value;
  return {
    codes: value.codes.filter((c) => c.name.toLowerCase().includes(q)
      || (c.values || []).some((v) => String(v).toLowerCase().includes(q))),
    truncated: false,
  };
}

/** 백틱 경로의 맨 앞·맨 끝 조각이면 따옴표까지 — 조각 범위는 따옴표 안쪽이다. */
function outerStart(token: Token): number {
  return token.path && token.start === token.path.start + 1 ? token.path.start : token.start;
}

function outerEnd(token: Token): number {
  const path = token.path;
  return path && token.end === (path.open ? path.end : path.end - 1) ? path.end : token.end;
}

/**
 * 저장된 조인 원문에서 술어와 그 안의 테이블 한정자 자리를 뽑는다. 원문은 `LEFT JOIN b ON a.x = b.y` ·
 * `FROM a, b WHERE …` · 술어만 세 모양이 섞여 있다 — 마지막 ON(없으면 WHERE) 뒤가 술어다.
 */
function parseJoin(join: { expr?: string; description?: string }, options: TokenizeOptions): ParsedJoin | null {
  const expr = join.expr || '';
  const tokens = tokenize(expr, options).filter((t) => t.type !== 'comment');
  if (tokens.length === 0) return null;
  let start = 0;
  tokens.forEach((t, i) => {
    if (t.type === 'keyword' && (t.upper === 'ON' || (t.upper === 'WHERE' && start === 0))) start = i + 1;
  });
  const pred = tokens.slice(start);
  if (pred.length === 0) return null;
  const qualifiers: ParsedJoin['qualifiers'] = [];
  for (let i = 0; i < pred.length; i++) {
    if (pred[i].type !== 'ident') continue;
    const chain = [pred[i]];
    let j = i + 1;
    while (pred[j]?.value === '.' && pred[j + 1]?.type === 'ident') {
      chain.push(pred[j + 1]);
      j += 2;
    }
    if (chain.length >= 2) {
      const table = chain[chain.length - 2];
      // 백틱 경로(`` `ds.a`.x ``)는 따옴표째 갈아 끼운다 — 안쪽만 바꾸면 별칭이 따옴표 안에 남는다.
      qualifiers.push({ name: table.value!, start: outerStart(chain[0]), end: outerEnd(table) });
    }
    i = j - 1;
  }
  if (qualifiers.length < 2) return null;
  return {
    expr,
    description: join.description || '',
    predStart: outerStart(pred[0]),
    predEnd: outerEnd(pred[pred.length - 1]),
    qualifiers,
    tables: [],
  };
}
