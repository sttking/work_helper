// web_quvi shared-js/sql-format.js(복사본)를 싣고 그 전역을 부른다 — 포매터 라이브러리가 아직 없으면 원문 그대로다.
import '@vendor/shared-js/sql-format.js';

export function formatSql(sql: string, dbType?: string | null): string {
  const g = window as unknown as { SqlFormat?: { format(sql: string, dbType?: string | null): string } };
  return g.SqlFormat ? g.SqlFormat.format(sql, dbType) : sql;
}
