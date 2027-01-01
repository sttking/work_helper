import { memo, useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent } from 'react';
import { t } from '../../i18n';
import { Button } from '../../components/Button';
import { Icon } from '../../components/Icon';
import { showAlert } from '../../components/Toast';
import { ChangeBar, show } from './ChangeBar';
import { selectInside } from './copying';

// 화면 밖 이만큼까지 미리 그리고, 더 멀어진 쪽은 그림을 버린다 — 긴 문서가 탭의 메모리를 다 쓰지 않게.
const AHEAD = '100% 0px';
const ZOOMS = [0.5, 0.75, 1, 1.25, 1.5, 2, 3];
const MAX_PAGE_WIDTH = 1100;

export interface PageSize {
  width: number;
  height: number;
}

export interface PageSpot {
  /** 1부터. */
  n: number;
  holder: HTMLElement;
  /** 그릴 폭(CSS px). */
  width: number;
  /** 쪽이 화면에서 멀어졌거나 폭이 바뀌었다 — 그리기를 멈추고 쥔 것을 놓는다. */
  signal: AbortSignal;
  /** 이 쪽의 제 크기를 알았다. */
  sized: (size: PageSize) => void;
}

interface Props {
  title: string;
  total: number;
  /** 그리기 전에 잡아 둘 크기. */
  sizeOf: (n: number) => PageSize;
  /** 한 쪽을 `holder` 에 그린다. 같은 문서면 같은 함수여야 한다 — 바뀌면 모든 쪽을 다시 그린다. */
  draw: (spot: PageSpot) => Promise<void>;
  /** 앞 판과 다른 곳마다 그것이 있는 쪽 — 견주는 중이면 null, 견주지 않으면 없다. */
  changes?: number[] | null;
}

/** 쪽으로 된 문서를 위에서 아래로 세운다 — 화면 가까이 온 쪽만 그리고, 폭에 맞추거나 크게 본다. */
export function DocumentPages({ title, total, sizeOf, draw, changes }: Props) {
  const [zoom, setZoom] = useState(1);
  const [page, setPage] = useState(1);
  const [width, setWidth] = useState(0);
  const area = useRef<HTMLDivElement>(null);

  useLayoutEffect(() => {
    const el = area.current!;
    const measure = () => {
      // 닫힌 패널의 폭은 0 이다 — 다시 열 때 처음부터 그리지 않게 그대로 둔다.
      const style = getComputedStyle(el);
      const inside = el.clientWidth - parseFloat(style.paddingLeft) - parseFloat(style.paddingRight);
      if (inside > 0) setWidth(Math.floor(inside));
    };
    measure();
    if (typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(measure);
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  // 폭이나 배율이 바뀌어도 칸 한가운데에 있던 자리에 머문다.
  const place = useRef(0);
  useLayoutEffect(() => {
    const el = area.current;
    if (el !== null) el.scrollTop = place.current * el.scrollHeight - el.clientHeight / 2;
  }, [zoom, width]);

  const onScroll = () => {
    const el = area.current!;
    if (el.clientHeight === 0) return;
    place.current = (el.scrollTop + el.clientHeight / 2) / el.scrollHeight;
    const middle = el.getBoundingClientRect().top + el.clientHeight / 2;
    const pages = [...el.querySelectorAll<HTMLElement>('.document-page')];
    // 쪽은 위에서 아래로 서 있다 — 천 쪽짜리에서 구를 때마다 모두 재지 않게 반씩 좁힌다.
    let low = 0;
    let high = pages.length - 1;
    while (low < high) {
      const at = (low + high) >> 1;
      if (pages[at].getBoundingClientRect().bottom < middle) low = at + 1;
      else high = at;
    }
    setPage(low + 1);
  };
  // 그려 둔 쪽에만 글이 있다 — 말하지 않으면 붙여 넣은 것이 문서 전체로 읽힌다.
  const onKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    if (!selectInside(e)) return;
    const drawn = e.currentTarget.querySelectorAll('.document-page__words').length;
    if (drawn < total) showAlert(t('document.selectedPages', { n: drawn, total }), 'warning');
  };
  const [at, setAt] = useState(-1);
  useEffect(() => setAt(changes && changes.length > 0 ? 0 : -1), [changes]);
  useEffect(() => {
    if (at < 0 || !changes || at >= changes.length) return;
    const page = `[data-page="${changes[at]}"]`;
    const mark = () => show(area.current, `${page} [data-change="${at}"]`);
    if (mark()) return;
    // 멀리 있는 쪽은 가야 그린다 — 다 그려지면 그 자리로 한 번 더 간다.
    show(area.current, page);
    let left = 40;
    const timer = setInterval(() => { if (mark() || --left === 0) clearInterval(timer); }, 100);
    return () => clearInterval(timer);
  }, [at, changes]);
  const step = ZOOMS.indexOf(zoom);
  const pageWidth = Math.min(width, MAX_PAGE_WIDTH) * zoom;
  return (
    <div className="document-view" data-testid="document-pages">
      <div className="document-bar">
        <span className="document-bar__at" data-testid="document-page">{t('document.page', { n: page, total })}</span>
        <Button variant="ghost" size="sm" square data-looks="keeps" disabled={step === 0} aria-label={t('document.zoomOut')} data-tooltip={t('document.zoomOut')}
          onClick={() => setZoom(ZOOMS[step - 1])}><span aria-hidden>−</span></Button>
        <span className="document-bar__zoom">{Math.round(zoom * 100)}%</span>
        <Button variant="ghost" size="sm" square data-looks="keeps" disabled={step === ZOOMS.length - 1} aria-label={t('document.zoomIn')} data-tooltip={t('document.zoomIn')}
          onClick={() => setZoom(ZOOMS[step + 1])}><Icon name="plus" /></Button>
      </div>
      {changes !== undefined && <ChangeBar count={changes?.length ?? null} at={at} onGo={setAt} />}
      <div className="document-pages" ref={area} onScroll={onScroll} onKeyDown={onKeyDown} tabIndex={0} role="region" aria-label={title}>
        {width > 0 && Array.from({ length: total }, (_, i) => (
          <Page key={i} n={i + 1} width={pageWidth} sizeOf={sizeOf} draw={draw} />
        ))}
      </div>
    </div>
  );
}

/** 한 쪽 — 화면 가까이 왔을 때만 그린다. */
const Page = memo(function Page({ n, width, sizeOf, draw }: { n: number; width: number } & Pick<Props, 'sizeOf' | 'draw'>) {
  const spot = useRef<HTMLDivElement>(null);
  const [near, setNear] = useState(false);
  const [size, setSize] = useState(() => sizeOf(n));
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    const el = spot.current!;
    if (typeof IntersectionObserver === 'undefined') {
      setNear(true);
      return;
    }
    const observer = new IntersectionObserver((seen) => setNear(seen[seen.length - 1].isIntersecting),
      { root: el.closest('.document-pages'), rootMargin: AHEAD });
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  useEffect(() => {
    if (!near) return;
    const holder = spot.current!;
    const leaving = new AbortController();
    const { signal } = leaving;
    setFailed(false);
    draw({ n, holder, width, signal, sized: (got) => { if (!signal.aborted) setSize(got); } })
      .catch(() => { if (!signal.aborted) setFailed(true); });
    return () => {
      leaving.abort();
      holder.replaceChildren();
    };
  }, [draw, n, near, width]);

  return (
    <div className="document-page" data-page={n} style={{ width, height: Math.round((width * size.height) / size.width) }}>
      {failed ? <p className="document-page__failed">{t('document.pageFailed', { n })}</p> : null}
      <div ref={spot} className="document-page__spot" />
    </div>
  );
});
