// web_quvi chat-js/chat/result-page.js 를 옮긴 것 — 답의 결과 행을 그리드 입력으로 바꾸고 마지막 성공 항목을 고른다. 항목은 도구
// 호출의 표 머리(TableHead)다.
import type { TableHead } from '../types';

export interface GridColumn {
  name: string;
  dataType: string;
  numeric: boolean;
  /** 값에 천 단위 쉼표를 끼워 보인다. 행이 든 값은 그대로다. */
  groupDigits: boolean;
  comment: string;
}

export interface ColumnMetadata {
  column?: string;
  label?: string;
  type?: string;
}

export function isSuccessItem(head: TableHead): boolean {
  return !head.error && head.columns.length > 0;
}

/**
 * 마지막 성공 항목 — 행이 나온 성공 항목 중 마지막, 없으면 성공 항목 중 마지막. 카드의 표와 「이렇게 이해했어요」 줄·데이터 상자가
 * 같은 항목을 가리켜야 해서 판정은 여기 하나뿐이다.
 *
 * web_quvi 는 문장이 없는 항목을 셈하지 않았다(SQL 이 아닌 표). 표 머리는 모두 답의 SQL 항목이고, 문장은 SQL 하한선 아래 사람에게
 * 실리지 않을 뿐이다 — 문장으로 가르면 그 사람에게는 답의 표가 없어진다.
 */
export function lastSuccessItem(items: TableHead[]): TableHead | null {
  const ok = items.filter((item) => item && isSuccessItem(item));
  for (let i = ok.length - 1; i >= 0; i--) {
    if ((ok[i].rowCount || 0) > 0) return ok[i];
  }
  return ok.length > 0 ? ok[ok.length - 1] : null;
}

// 표시 타입을 integer 로 잘못 가른 연도 칸('2,026')의 안전망 — 이름 끝이 연도·년도·year 인 칸만 본다.
// 끝에 붙여 '연도별 매출'·'yearly_sales' 같은 양 칸이 걸리지 않게 한다. 페이지마다 값이 달라 값으로는 가르지 않는다.
const YEAR_NAME = /(\uC5F0\uB3C4|\uB144\uB3C4|year)$/i;

function isYearColumn(m: ColumnMetadata | undefined): boolean {
  return YEAR_NAME.test((m?.label || '').trim()) || YEAR_NAME.test((m?.column || '').trim());
}

/**
 * 채팅 표 → 그리드 입력. 행은 `columnMetadata` 순서의 배열로 온다. 그리드 컬럼 이름은 라벨이고 물리 이름은 `keys` 에 따로 든다.
 * `__note_*` 는 내부 행 식별자라 보이지 않는다.
 */
export function toGridResult(columnMetadata: ColumnMetadata[] | null | undefined, rows: unknown[] | null | undefined):
  { columns: GridColumn[]; keys: string[]; rows: unknown[][] } {
  const keep = (columnMetadata || []).map((m, i) => [m, i] as const)
    .filter(([m]) => !(m?.column || '').startsWith('__note_'));
  const columns = keep.map(([m]) => {
    const type = (m?.type || '').toLowerCase();
    const numeric = type === 'integer' || type === 'number';
    return {
      name: m?.label || m?.column || '',
      dataType: m?.type || '',
      numeric,
      // 쉼표는 답의 결과에만 — 여기 type 은 LABEL 이 양인지 가린 표시 타입이다. SQL 편집기 직접 실행·테이블
      // 미리보기는 물리 타입이라 ID·연도 칸도 숫자로 와서 쉼표를 찍으면 안 된다.
      groupDigits: numeric && !isYearColumn(m),
      comment: m?.label && m.label !== m.column ? (m.column ?? '') : '',
    };
  });
  const keys = keep.map(([m]) => m?.column || '');
  const toRow = (row: unknown): unknown[] => Array.isArray(row)
    ? keep.map(([, i]) => row[i])
    : keep.map(([m]) => (row as Record<string, unknown> | null)?.[m.column ?? '']);
  return { columns, keys, rows: (rows || []).map(toRow) };
}
