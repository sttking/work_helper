import { memo, useId, useMemo, useRef, useState, type CSSProperties } from 'react';
import { t } from '../../i18n';
import { cx } from '../../components/cx';
import { tabPanelProps, Tabs } from '../../components/Tabs';
import { ChangeBar, useChangeSteps } from './ChangeBar';
import { sheetChanges } from './changes';
import { FileCopyBar, selectInside } from './copying';
import type { CellStyle, Sheet } from './document';
import type { PlainText } from './plainFile';

/** 엑셀 파일 — 시트마다 탭 하나, 그 아래 행 번호와 열 글자가 붙은 표. CSV 는 이름 없는 시트 하나라 탭이 없다. */
export function SheetBook({ title, sheets, styles, source, before }: {
  title: string; sheets: Sheet[]; styles: CellStyle[]; source?: PlainText; before?: Sheet[];
}) {
  const [at, setAt] = useState('0');
  const id = useId();
  const sheet = sheets[Number(at)];
  // CSV 와 이름이 바뀐 하나뿐인 시트는 이름이 아니라 자리로 맞춘다.
  const alone = sheets.length === 1 && before?.length === 1;
  const priorOf = (s: Sheet) => (alone ? before[0] : before?.find((b) => b.name === s.name));
  const compared = useMemo(() => before && sheets.map((s) => sheetChanges(priorOf(s), s)),
    // eslint-disable-next-line react-hooks/exhaustive-deps -- priorOf 는 이 둘만 읽는다
    [before, sheets]);
  const area = useRef<HTMLDivElement>(null);
  const changes = compared?.[Number(at)];
  const places = useMemo(() => changes && placesOf(changes.cells), [changes]);
  const steps = useChangeSteps(area, places?.count ?? null);
  if (sheet === undefined) return <p className="document-note">{t('document.sheet.empty')}</p>;
  const named = sheets.length > 1 || sheet.name !== '';
  const notes = [
    (sheet.rows ?? []).length === 0 && t(named ? 'document.sheet.empty' : 'document.empty'),
    sheet.more && t(named ? 'document.sheet.more' : 'document.cut'),
    sheet.drawings && t('document.sheet.drawings'),
    sheet.formulas && t('document.sheet.formulas'),
  ].filter(Boolean);
  const gone = before?.filter((b) => !alone && !sheets.some((s) => s.name === b.name)).map((b) => b.name) ?? [];
  const beside = changes && [
    changes.isNew && t('document.changes.newSheet'),
    changes.removedRows.length > 0 && t('document.changes.rowsGone', { count: changes.removedRows.length, rows: changes.removedRows.slice(0, 3).map((r) => `「${clip(r)}」`).join(' ') }),
    changes.removedColumns > 0 && t('document.changes.columnsGone', { count: changes.removedColumns }),
    gone.length > 0 && t('document.changes.sheetsGone', { names: gone.join(', ') }),
  ].filter(Boolean).join(' ');
  return (
    <div className="document-view" data-testid="document-sheets">
      {/* 하나뿐이어도 시트의 이름은 보인다. */}
      {named && (
        <Tabs className="document-sheets" aria-label={title} idPrefix={id} value={at} onChange={setAt}
          tabs={sheets.map((s, i) => ({ id: String(i), label: compared && (compared[i].isNew || compared[i].cells.size > 0 || compared[i].removedRows.length > 0 || compared[i].removedColumns > 0)
            ? t('document.changes.sheet', { name: s.name }) : s.name }))} />
      )}
      {places && <ChangeBar count={places.count} at={steps.at} onGo={steps.setAt} note={beside}
        partial={sheet.more || priorOf(sheet)?.more} />}
      {notes.length > 0 && <p className="document-note" data-testid="document-note">{notes.join(' ')}</p>}
      {source && <FileCopyBar title={title} text={source.text} cut={source.cut} />}
      {/* 파일이 정한 색은 흰 종이를 전제한다 — 어두운 테마에서도 밝은 종이에 그린다. */}
      <div key={at} ref={area} className="document-sheet" data-theme-preview="light" tabIndex={0}
        // 열 글자 줄까지 고르면 붙여 넣은 표 위에 빈 행이 생긴다.
        onKeyDown={(e) => selectInside(e, e.currentTarget.querySelector('tbody'))}
        {...(named ? tabPanelProps(id, at) : { role: 'region', 'aria-label': title })}>
        <Grid sheet={sheet} styles={styles} changed={changes?.cells} places={places?.first} />
      </div>
    </div>
  );
}

const clip = (text: string) => (text.length > 40 ? `${text.slice(0, 40)}…` : text);

/** 한 행에서 나란히 바뀐 칸은 한 곳이다 — 그 첫 칸에 번호를 단다. */
function placesOf(cells: Map<string, string | null>): { count: number; first: Map<string, number> } {
  const at = [...cells.keys()].map((key) => key.split(':').map(Number)).sort((a, b) => a[0] - b[0] || a[1] - b[1]);
  const first = new Map<string, number>();
  at.forEach(([row, column], i) => {
    const [lastRow, lastColumn] = i === 0 ? [-1, -1] : at[i - 1];
    if (row !== lastRow || column !== lastColumn + 1) first.set(`${row}:${column}`, first.size);
  });
  return { count: first.size, first };
}

/** 0 → A, 26 → AA. */
export function columnName(at: number): string {
  let name = '';
  for (let n = at + 1; n > 0; n = Math.floor((n - 1) / 26)) name = String.fromCharCode(65 + ((n - 1) % 26)) + name;
  return name;
}

const wasSaid = (was: string | null) => (was === null ? t('document.changes.added')
  : was === '' ? t('document.changes.wasEmpty') : t('document.changes.was', { text: was }));

const DEFAULT_CHARS = 9;
const MAX_CHARS = 80;
// 온전한 시트의 병합은 겹치지 않아 표의 칸 수를 넘지 않는다 — 겹친 병합을 수천 개 적은 파일이 탭을 멈추지 못하게 여기서 그친다.
const MAX_MERGED_CELLS = 200_000;
const px = (chars: number) => Math.round(Math.min(chars, MAX_CHARS) * 7.5 + 14);

function cssOf(s: CellStyle | undefined): CSSProperties | undefined {
  if (s === undefined) return undefined;
  return {
    fontWeight: s.bold ? 700 : undefined,
    fontStyle: s.italic ? 'italic' : undefined,
    textDecoration: [s.underline && 'underline', s.strike && 'line-through'].filter(Boolean).join(' ') || undefined,
    textAlign: s.align,
    color: s.color,
    backgroundColor: s.fill,
  };
}

/** 병합한 자리 — 첫 칸이 차지할 크기(숨긴 행·열은 빼고)와, 그 칸에 덮여 그리지 않을 칸들. */
export function spansOf(merges: NonNullable<Sheet['merges']>, lastRow: number, lastColumn: number,
  hiddenRow: (n: number) => boolean, hiddenColumn: (at: number) => boolean) {
  const spans = new Map<string, { rows: number; columns: number }>();
  const covered = new Set<string>();
  let merged = 0;
  for (const [row, column, height, width] of merges) {
    // 글이 든 범위까지만 편다 — 빈 채로 끝없이 병합한 시트가 표를 늘리지 않게.
    const toRow = Math.min(row + height - 1, lastRow);
    const toColumn = Math.min(column + width - 1, lastColumn);
    if (toRow < row || toColumn < column || covered.has(`${row}:${column}`)) continue;
    merged += (toRow - row + 1) * (toColumn - column + 1);
    if (merged > MAX_MERGED_CELLS) break;
    let shownRows = 0;
    let shownColumns = 0;
    for (let r = row; r <= toRow; r++) if (!hiddenRow(r)) shownRows++;
    for (let c = column; c <= toColumn; c++) if (!hiddenColumn(c)) shownColumns++;
    for (let r = row; r <= toRow; r++) for (let c = column; c <= toColumn; c++) covered.add(`${r}:${c}`);
    covered.delete(`${row}:${column}`);
    spans.set(`${row}:${column}`, { rows: Math.max(1, shownRows), columns: Math.max(1, shownColumns) });
  }
  return { spans, covered };
}

const Grid = memo(function Grid({ sheet, styles, changed, places }: {
  sheet: Sheet; styles: CellStyle[]; changed?: Map<string, string | null>; places?: Map<string, number>;
}) {
  const rows = new Map((sheet.rows ?? []).map((r) => [r.n, r]));
  const columns = new Map((sheet.columns ?? []).map((c) => [c.at ?? 0, c]));
  let lastRow = 0;
  let lastColumn = -1;
  for (const row of rows.values()) {
    if ((row.cells ?? []).length === 0) continue;
    lastRow = Math.max(lastRow, row.n);
    for (const cell of row.cells ?? []) lastColumn = Math.max(lastColumn, cell.at ?? 0);
  }
  for (const key of changed?.keys() ?? []) {
    const [row, column] = key.split(':').map(Number);
    lastRow = Math.max(lastRow, row);
    lastColumn = Math.max(lastColumn, column);
  }
  if (lastRow === 0) return null;
  const hidden = (at: number) => columns.get(at)?.hidden === true;
  const { spans, covered } = spansOf(sheet.merges ?? [], lastRow, lastColumn, (n) => rows.get(n)?.hidden === true, hidden);
  const shown = Array.from({ length: lastColumn + 1 }, (_, c) => c).filter((c) => !hidden(c));
  const widths = shown.map((c) => px(columns.get(c)?.width ?? DEFAULT_CHARS));
  return (
    <table className="document-grid" style={{ width: `calc(3rem + ${widths.reduce((a, b) => a + b, 0)}px)` }}>
      <colgroup><col className="document-grid__side" />{shown.map((c, i) => <col key={c} style={{ width: widths[i] }} />)}</colgroup>
      <thead><tr><th aria-hidden />{shown.map((c) => <th key={c} scope="col">{columnName(c)}</th>)}</tr></thead>
      <tbody>
        {Array.from({ length: lastRow }, (_, i) => i + 1).filter((n) => !rows.get(n)?.hidden).map((n) => {
          const cells = new Map((rows.get(n)?.cells ?? []).map((cell) => [cell.at ?? 0, cell]));
          return (
            <tr key={n}>
              <th scope="row">{n}</th>
              {shown.map((c) => {
                if (covered.has(`${n}:${c}`)) return null;
                const cell = cells.get(c);
                const style = cell?.style === undefined ? undefined : styles[cell.style];
                const span = spans.get(`${n}:${c}`);
                const was = changed?.get(`${n}:${c}`);
                const full = cell && cell.text.length > 12 ? cell.text : undefined;
                return (
                  <td key={c} rowSpan={span?.rows} colSpan={span?.columns} style={cssOf(style)} data-change={places?.get(`${n}:${c}`)}
                    className={cx(style?.wrap && 'document-grid__wrap', was !== undefined && 'document-grid__changed')}
                    title={was === undefined ? full : wasSaid(was)}>{cell?.text}</td>
                );
              })}
            </tr>
          );
        })}
      </tbody>
    </table>
  );
});
