// web_quvi chat-js/chat/db-grid.js 를 옮긴 것 — 결과 표. SQL 결과와 답의 표가 같은 표를 쓴다. 표의 보기 옵션은 헤더 우클릭 메뉴에
// 있고, 메뉴는 보이지 않는 자리라 헤더 툴팁 끝에 우클릭으로 무엇을 할 수 있는지 적는다.
//
// 표는 고정 레이아웃(table-layout: fixed)이고 보이는 행·열만 DOM 에 있다. 폭 하나를 바꾸는 비용이 DOM 에 있는 칸 수에 비례해서다 —
// 76열 표에서 300행이면 폭 변경 한 번에 레이아웃 ~45ms·프레임 ~140ms, 40행이면 7ms·22ms 였다(headless Chromium 실측). 폭은 첫 행이
// 들어올 때 받은 값으로 한 번 맞추고 이후엔 <col> 이 정한다. 스크롤 컨테이너는 표의 부모다.
import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type PointerEvent as ReactPointerEvent } from 'react';
import { t } from '../../i18n';
import { CtxMenu } from './CtxMenu';
import { onSize } from '../../screen/size';
import type { GridColumn } from './result-page';

/** 보이는 구간 위아래로 더 그려 두는 행 수 — 짧은 스크롤마다 다시 그리지 않게. */
const OVERSCAN_ROWS = 20;
const OVERSCAN_COLS = 3;
/** 첫 맞춤의 상한 — 긴 값 하나가 칸을 화면 너비로 키우지 않게. */
const INITIAL_FIT_MAX_PX = 300;
const FALLBACK_ROW_PX = 33;

const ROWNUM_KEY = '\u0000rownum';
const DEFAULT_COLUMN_PX = 150;
const MIN_COLUMN_PX = 48;
const MAX_AUTOFIT_PX = 1000;
/** 자동 맞춤이 훑는 행 수 상한 — 수천 행이 붙은 표에서 모든 열 맞춤이 멈추지 않게(1000행 ≈ 0.45s). */
const AUTOFIT_SAMPLE_ROWS = 500;

interface Span {
  from: number;
  to: number;
  colFrom: number;
  colTo: number;
}

/**
 * @param widths   앞 표에서 맞춰 둔 폭 — 필터·정렬로 다시 그린 표에 물려준다. 있으면 그것으로 서고, 없으면 첫 행이 들어올 때 내용에 맞춘다
 * @param onWidths 폭이 바뀔 때마다 — 다시 그릴 표에 물려줄 손잡이다
 */
export function DbGrid({ columns, rows, widths: initialWidths, onWidths }: {
  columns: GridColumn[]; rows: unknown[][]; widths?: Map<string, number>;
  onWidths?: (widths: Map<string, number>) => void;
}) {
  const tableRef = useRef<HTMLTableElement>(null);
  const tbodyRef = useRef<HTMLTableSectionElement>(null);
  const [widths, setWidths] = useState<Map<string, number>>(() => new Map(initialWidths || []));
  const sized = useRef((initialWidths?.size || 0) > 0);
  const rowHeight = useRef(0);
  const [rowPx, setRowPx] = useState(0);
  const [span, setSpan] = useState<Span>(() => ({
    from: 0, to: Math.min(rows.length, OVERSCAN_ROWS * 2), colFrom: 0, colTo: columns.length,
  }));
  const [menu, setMenu] = useState<{ x: number; y: number; name: string } | null>(null);
  const reportWidths = useRef(onWidths);
  reportWidths.current = onWidths;
  const firstWidths = useRef(true);
  useEffect(() => {
    if (firstWidths.current) {
      firstWidths.current = false;
      return;
    }
    reportWidths.current?.(widths);
  }, [widths]);

  const layout = useMemo(() => {
    const rownum = widths.get(ROWNUM_KEY) || 56;
    let total = rownum;
    const colLefts: number[] = [];
    const px = columns.map((col) => {
      const w = widths.get(col.name) || DEFAULT_COLUMN_PX;
      colLefts.push(total);
      total += w;
      return w;
    });
    colLefts.push(total);
    return { rownum, px, colLefts, total };
  }, [columns, widths]);

  const live = useRef({ rows, columns, colLefts: layout.colLefts });
  live.current = { rows, columns, colLefts: layout.colLefts };

  /** 스크롤 위치에 맞는 행·열 구간. 이미 그린 구간 안에서 여유가 남아 있으면 `force` 가 아닌 한 그대로 둔다. */
  const renderWindow = useCallback((force: boolean) => {
    const { rows, columns, colLefts } = live.current;
    const table = tableRef.current;
    const scroller = table?.parentElement;
    const n = columns.length;
    if (!table || !table.isConnected || !scroller) {
      if (force) setSpan(same({ from: 0, to: Math.min(rows.length, OVERSCAN_ROWS * 2), colFrom: 0, colTo: n }));
      return;
    }
    const rh = rowHeight.current || FALLBACK_ROW_PX;
    const top = Math.max(0, scroller.scrollTop - table.offsetTop - (table.tHead?.offsetHeight || 0));
    const firstVisible = Math.min(rows.length, Math.floor(top / rh));
    const lastVisible = Math.min(rows.length, Math.ceil((top + scroller.clientHeight) / rh));

    const left = scroller.scrollLeft;
    const right = left + scroller.clientWidth;
    let firstCol = 0;
    while (firstCol < n && colLefts[firstCol + 1] <= left) firstCol++;
    let lastCol = firstCol;
    while (lastCol < n && colLefts[lastCol] < right) lastCol++;

    setSpan((prev) => {
      const rowsCovered = firstVisible >= prev.from && lastVisible <= prev.to
        && (firstVisible - prev.from >= OVERSCAN_ROWS / 4 || prev.from === 0)
        && (prev.to - lastVisible >= OVERSCAN_ROWS / 4 || prev.to === rows.length);
      const colsCovered = firstCol >= prev.colFrom && lastCol <= prev.colTo;
      if (!force && rowsCovered && colsCovered) return prev;
      return same({
        from: Math.max(0, firstVisible - OVERSCAN_ROWS), to: Math.min(rows.length, lastVisible + OVERSCAN_ROWS),
        colFrom: Math.max(0, firstCol - OVERSCAN_COLS), colTo: Math.min(n, lastCol + OVERSCAN_COLS),
      })(prev);
    });
  }, []);

  // 행이 더해졌거나 폭이 바뀌면 화면에 드는 구간이 달라진다.
  useLayoutEffect(() => renderWindow(true), [rows, layout, renderWindow]);

  useEffect(() => {
    const scroller = tableRef.current?.parentElement;
    if (!scroller) return;
    let frame = 0;
    const schedule = () => {
      if (frame) return;
      frame = requestAnimationFrame(() => {
        frame = 0;
        renderWindow(false);
      });
    };
    scroller.addEventListener('scroll', schedule, { passive: true });
    // 크기가 바뀌면 보이는 행 수가 달라진다 — 숨겨져 있다 나타날 때(높이 0 → 실제 높이)도 여기로 온다.
    const observer = typeof ResizeObserver !== 'undefined' ? new ResizeObserver(schedule) : null;
    observer?.observe(scroller);
    return () => {
      scroller.removeEventListener('scroll', schedule);
      observer?.disconnect();
      if (frame) cancelAnimationFrame(frame);
    };
  }, [renderWindow]);

  // 글자 크기가 바뀌면 행 높이를 다시 잰다.
  useEffect(() => onSize(() => { rowHeight.current = 0; setRowPx(FALLBACK_ROW_PX); renderWindow(true); }), [renderWindow]);

  useLayoutEffect(() => {
    const tbody = tbodyRef.current;
    const table = tableRef.current;
    if (!tbody || !table) return;
    if (!rowHeight.current) {
      const measured = tbody.querySelector('tr:not(.db-grid-spacer)')?.getBoundingClientRect().height;
      if (measured) {
        rowHeight.current = measured;
        setRowPx(measured);
        // 추정 높이로 잡은 구간이 틀렸을 수 있다 — 실측값으로 한 번 더 맞춘다.
        if (Math.abs(measured - FALLBACK_ROW_PX) > 0.5) renderWindow(true);
      }
    }
    if (!sized.current && rows.length > 0 && table.isConnected) {
      sized.current = true;
      const fitted = measureColumns(table, tbody, columns, rows, columns.map((_, i) => i), INITIAL_FIT_MAX_PX);
      if (fitted) setWidths(new Map(columns.map((col, i) => [col.name, fitted[i]])));
    }
  });

  const fit = (indexes: number[]) => {
    const table = tableRef.current;
    const tbody = tbodyRef.current;
    if (!table || !tbody) return;
    const fitted = measureColumns(table, tbody, columns, rows, indexes, MAX_AUTOFIT_PX);
    if (!fitted) return;
    setWidths((prev) => {
      const next = new Map(prev);
      indexes.forEach((index, i) => next.set(columns[index].name, fitted[i]));
      return next;
    });
  };
  const fitColumn = (name: string) => fit([columns.findIndex((col) => col.name === name)]);
  const fitAll = () => fit(columns.map((_, i) => i));

  /**
   * 끄는 동안에는 표를 건드리지 않는다 — 세로 안내선만 움직이고 놓을 때 한 번 반영한다. 폭을 바꾸면 고정 레이아웃이어도 오른쪽 칸
   * 전부가 다시 배치·페인트되는데, 그걸 프레임마다 하면 브라우저 전체가 끌린다. 안내선 이동은 transform 이라 합성만 한다.
   */
  const startResize = (e: ReactPointerEvent<HTMLDivElement>, name: string) => {
    if (e.button !== 0) return;
    e.preventDefault();
    e.stopPropagation();
    const handle = e.currentTarget;
    const th = handle.parentElement as HTMLElement;
    const table = tableRef.current;
    if (!table) return;
    const startX = e.clientX;
    const thRect = th.getBoundingClientRect();
    const startWidth = thRect.width;
    handle.setPointerCapture?.(e.pointerId);
    // ⛔ 여기서 표에 클래스를 붙이지 말 것(커서·user-select 용이라도) — 표 전체 칸의 스타일이 다시 계산돼 누를 때·놓을 때 각각
    //    ~85ms 가 든다(실측). 커서는 pointer capture 가 손잡이 것을 유지한다.
    const bounds = (table.parentElement || table).getBoundingClientRect();
    const guide = resizeGuide();
    guide.style.top = `${bounds.top}px`;
    guide.style.height = `${bounds.height}px`;
    guide.style.left = `${thRect.right}px`;
    guide.style.transform = '';
    guide.hidden = false;

    const widthAt = (x: number) => Math.max(MIN_COLUMN_PX, Math.round(startWidth + x - startX));
    let lastX = startX;
    const move = (ev: PointerEvent) => {
      lastX = ev.clientX;
      guide.style.transform = `translateX(${thRect.left + widthAt(lastX) - thRect.right}px)`;
    };
    const up = () => {
      handle.removeEventListener('pointermove', move);
      handle.removeEventListener('pointerup', up);
      handle.removeEventListener('pointercancel', up);
      guide.hidden = true;
      if (lastX === startX) return;
      setWidths((prev) => new Map(prev).set(name, widthAt(lastX)));
    };
    handle.addEventListener('pointermove', move);
    handle.addEventListener('pointerup', up);
    handle.addEventListener('pointercancel', up);
  };

  const n = columns.length;
  const from = Math.min(span.from, rows.length);
  const to = Math.min(span.to, rows.length);
  const colFrom = Math.min(span.colFrom, n);
  const colTo = Math.min(span.colTo, n);
  const rh = rowPx || FALLBACK_ROW_PX;
  const hint = t('chat_db.grid.hint.width');

  return (
    <>
      <table ref={tableRef} className="db-grid" style={{ width: `${layout.total}px`, minWidth: `${layout.total}px` }}>
        <colgroup>
          <col style={{ width: `${layout.rownum}px` }} />
          {layout.px.map((px, i) => <col key={i} style={{ width: `${px}px` }} />)}
        </colgroup>
        <thead>
          <tr>
            {/* 좌상단 칸은 비워 둔다 — 표 도구에서 이 자리는 관례상 "전체 선택" 이다. */}
            <th className="db-grid-rownum" />
            {columns.map((col, i) => {
              const base = (col.comment ? `${col.name} (${col.dataType}) — ${col.comment}` : `${col.name} (${col.dataType})`) + `\n${hint}`;
              return (
              <th key={i} data-column={col.name} className={col.numeric ? 'is-numeric' : undefined} title={base}
                onContextMenu={(e) => {
                  e.preventDefault();
                  setMenu({ x: e.clientX, y: e.clientY, name: col.name });
                }}>
                <div className="db-grid-head-name">
                  <span className="db-grid-head-label">{col.name}</span>
                </div>
                <div className="db-grid-head-type">{col.dataType || ''}</div>
                <div className="db-grid-resizer" title={t('chat_db.grid.resizer')}
                  onPointerDown={(e) => startResize(e, col.name)}
                  onDoubleClick={(e) => { e.stopPropagation(); fitColumn(col.name); }}
                  onClick={(e) => e.stopPropagation()} />
              </th>
              );
            })}
          </tr>
        </thead>
        <tbody ref={tbodyRef}>
          {from > 0 && <Spacer span={n + 1} height={from * rh} />}
          {rows.slice(from, to).map((row, k) => (
            <tr key={from + k}>
              <td className="db-grid-rownum">{String(from + k + 1)}</td>
              {colFrom > 0 && <td className="db-grid-gap" colSpan={colFrom} />}
              {columns.slice(colFrom, colTo).map((col, j) => {
                const value = row[colFrom + j];
                const cls = value === null || value === undefined ? 'is-null' : col.numeric ? 'is-numeric' : undefined;
                return <td key={colFrom + j} className={cls}>{cellText(value, col.groupDigits)}</td>;
              })}
              {colTo < n && <td className="db-grid-gap" colSpan={n - colTo} />}
            </tr>
          ))}
          {to < rows.length && <Spacer span={n + 1} height={(rows.length - to) * rh} />}
        </tbody>
      </table>
      {menu && (
        <CtxMenu x={menu.x} y={menu.y} onClose={() => setMenu(null)} items={[
          { label: t('chat_db.grid.fitColumn'), icon: 'fitWidth', action: () => fitColumn(menu.name) },
          { label: t('chat_db.grid.fitAll'), icon: 'fitWidth', action: fitAll },
        ]} />
      )}
    </>
  );
}

function Spacer({ span, height }: { span: number; height: number }) {
  return <tr className="db-grid-spacer"><td colSpan={span} style={{ height: `${height}px` }} /></tr>;
}

function same(next: Span): (prev: Span) => Span {
  return (prev) => (prev.from === next.from && prev.to === next.to && prev.colFrom === next.colFrom && prev.colTo === next.colTo
    ? prev : next);
}

/** 끄는 동안 뜨는 세로 안내선 — 한 벌을 만들어 두고 켜고 끈다. 끌 때마다 body 에 붙였다 떼면 그때마다 문서 스타일이 다시 계산된다. */
let guideEl: HTMLDivElement | null = null;
function resizeGuide(): HTMLDivElement {
  if (!guideEl || !guideEl.isConnected) {
    guideEl = document.createElement('div');
    guideEl.className = 'db-grid-resize-guide';
    guideEl.hidden = true;
    document.body.appendChild(guideEl);
  }
  return guideEl;
}

let measureCanvas: HTMLCanvasElement | null = null;

/**
 * 헤더(이름·타입)와 지금까지 받은 값 중 가장 긴 것에 맞춘 폭들. DOM 이 아니라 받은 값으로 잰다 — DOM 에는 보이는 행만 있다. 글꼴·여백은
 * 칸마다 같아 한 번만 읽는다. 숫자 칸만 숫자 글자 폭이 달라(tabularDigitPx) 따로 재고, 말줄임으로 자릿수를 잃지 않게 그 값 폭은
 * `maxPx` 를 받지 않는다(헤더 폭은 받는다). 글자를 잴 수 없는 곳이면 null.
 */
function measureColumns(table: HTMLTableElement, tbody: HTMLTableSectionElement, columns: GridColumn[], rows: unknown[][],
  indexes: number[], maxPx: number): number[] | null {
  measureCanvas = measureCanvas || document.createElement('canvas');
  const ctx = measureCanvas.getContext('2d');
  const headCells = table.tHead?.rows[0]?.cells;
  if (!ctx || !headCells || indexes.length === 0) return null;
  const sampleHead = headCells[indexes[0] + 1] as HTMLElement;
  const headChrome = horizontalChrome(sampleHead);
  const labelFont = fontOf(sampleHead.querySelector('.db-grid-head-label'));
  const typeEl = sampleHead.querySelector<HTMLElement>('.db-grid-head-type');
  const typeFont = typeEl && typeEl.offsetParent !== null ? fontOf(typeEl) : null;

  const sampleCell = tbody.querySelector<HTMLElement>('td:not(.db-grid-rownum):not(.db-grid-gap)');
  const cellChrome = sampleCell ? horizontalChrome(sampleCell) : 0;
  const cellFont = sampleCell ? fontOf(sampleCell) : null;
  const sample = Math.min(rows.length, AUTOFIT_SAMPLE_ROWS);
  let digitPx = 0;
  if (cellFont && indexes.some((index) => columns[index]?.numeric)) {
    ctx.font = cellFont;
    digitPx = tabularDigitPx(tbody, ctx);
  }

  return indexes.map((index) => {
    const numeric = columns[index]?.numeric === true;
    const th = headCells[index + 1];
    ctx.font = labelFont;
    let widest = ctx.measureText(th.querySelector('.db-grid-head-label')?.textContent || '').width;
    if (typeFont) {
      ctx.font = typeFont;
      widest = Math.max(widest, ctx.measureText(th.querySelector('.db-grid-head-type')?.textContent || '').width);
    }
    widest += headChrome;
    const headWidest = widest;
    let valueWidest = 0;
    if (cellFont) {
      ctx.font = cellFont;
      // 글자 수 × 가장 넓은 글자 폭으로도 지금 최댓값을 못 넘는 값은 재지 않는다 — 결과는 같고, 76열 × 수백 행을 전부
      // measureText 하면 그것만 수백 ms 다. 숫자 칸은 헤더 폭과 상한이 달라 값끼리의 최댓값과 비교한다.
      const glyph = widestGlyph(ctx);
      for (let i = 0; i < sample; i++) {
        const text = cellText(rows[i][index], columns[index]?.groupDigits);
        if (text.length * glyph + cellChrome <= (numeric ? valueWidest : widest)) continue;
        const width = textWidth(ctx, text, numeric ? digitPx : 0) + cellChrome;
        widest = Math.max(widest, width);
        valueWidest = Math.max(valueWidest, width);
      }
    }
    const fitPx = (px: number) => Math.max(MIN_COLUMN_PX, Math.ceil(px) + 2);
    if (!numeric) return Math.min(maxPx, fitPx(widest));
    return Math.max(Math.min(maxPx, fitPx(headWidest)), Math.min(MAX_AUTOFIT_PX, fitPx(valueWidest)));
  });
}

/** 칸에 그려질 글자 폭. `digitPx` 가 0 보다 크면 숫자 글자는 모두 그 폭이다(숫자 칸의 tabular-nums). */
export function textWidth(ctx: { measureText(text: string): { width: number } }, text: string, digitPx: number): number {
  if (!(digitPx > 0)) return ctx.measureText(text).width;
  const rest = text.replace(/\d/g, '');
  return ctx.measureText(rest).width + (text.length - rest.length) * digitPx;
}

/**
 * 숫자 칸의 숫자 한 글자 폭 — 숫자 칸은 tabular-nums 인데 canvas 엔 그 속성이 없어, canvas 로 재면 비례 숫자라 좁게 나와 큰 값의
 * 끝자리가 말줄임에 잘린다. 그래서 숫자 칸 하나를 잠깐 그려 잰다. tabular 숫자가 없는 글꼴이면 canvas 로 잰 가장 넓은 숫자와 큰 쪽을
 * 쓴다(ctx 에 칸 글꼴이 걸려 있어야 한다).
 */
function tabularDigitPx(tbody: HTMLTableSectionElement, ctx: CanvasRenderingContext2D): number {
  const probe = document.createElement('span');
  probe.textContent = '0123456789';
  const td = document.createElement('td');
  td.className = 'is-numeric';
  td.appendChild(probe);
  const tr = document.createElement('tr');
  tr.appendChild(td);
  tbody.appendChild(tr);
  const drawn = probe.getBoundingClientRect().width / 10;
  tr.remove();
  let widest = drawn;
  for (let d = 0; d <= 9; d++) widest = Math.max(widest, ctx.measureText(String(d)).width);
  return widest;
}

/** 지금 글꼴에서 한 글자가 가질 수 있는 폭의 상한 추정 — 한글 전각·대문자 W 중 넓은 쪽에 여유를 둔다. */
function widestGlyph(ctx: CanvasRenderingContext2D): number {
  // '가' 는 화면 글이 아니라 전각 글자 폭을 재는 표본이다.
  return Math.max(ctx.measureText('\uAC00').width, ctx.measureText('W').width, ctx.measureText('@').width) * 1.2;
}

// canvas 에 넘길 글꼴. getComputedStyle().font 는 tabular-nums 처럼 단축 속성으로 못 적는 값이 있으면 빈 문자열이 온다.
function fontOf(el: Element | null): string {
  if (!el) return '';
  const style = getComputedStyle(el);
  return `${style.fontStyle} ${style.fontWeight} ${style.fontSize} ${style.fontFamily}`;
}

function horizontalChrome(el: Element): number {
  const style = getComputedStyle(el);
  return (['paddingLeft', 'paddingRight', 'borderLeftWidth', 'borderRightWidth'] as const)
    .reduce((sum, key) => sum + (parseFloat(style[key]) || 0), 0);
}

export function cellText(value: unknown, grouped: boolean | undefined): string {
  if (value === null || value === undefined) return 'NULL';
  return grouped ? groupDigits(String(value)) : String(value);
}

/**
 * 숫자 글자에 천 단위 쉼표. Intl 을 거치지 않는 이유: 큰 정수·긴 소수가 문자열로 오면 Number 로 바꾸는 순간 자릿수를 잃는다 — 쉼표만
 * 끼우면 받은 값의 자리를 그대로 둔다. 숫자 모양이 아니면(지수 표기 등) 그대로 둔다.
 */
export function groupDigits(text: string): string {
  const m = /^(-?)(\d+)(\.\d+)?$/.exec(text);
  if (!m) return text;
  return m[1] + m[2].replace(/\B(?=(\d{3})+(?!\d))/g, ',') + (m[3] || '');
}
