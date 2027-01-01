import { useCallback, useEffect, useState } from 'react';
import { t } from '../../i18n';
import { Loading } from '../../components/Loading';
import { DocumentPages, type PageSpot } from './DocumentPages';
import { openHangul, type HangulDocument, type HangulWord } from './hangulDocument';

/** 한글 문서를 쪽마다 그린다. 쪽은 그림(`img`)으로만 서므로 문서가 품은 스크립트·링크·바깥 그림은 돌지도 불리지도 않는다. */
export default function HangulPages({ title, bytes, onRefused }: { title: string; bytes: Uint8Array; onRefused: (e: unknown) => void }) {
  const [doc, setDoc] = useState<HangulDocument | null>(null);

  useEffect(() => {
    const closing = new AbortController();
    openHangul(bytes, closing.signal).then(setDoc, (e: unknown) => { if (!closing.signal.aborted) onRefused(e); });
    return () => closing.abort();
  }, [bytes, onRefused]);

  const draw = useCallback((spot: PageSpot) => drawPage(doc!, spot), [doc]);
  const sizeOf = useCallback((n: number) => doc!.pages[n - 1], [doc]);

  if (doc === null) return <Loading center text={t('document.opening')} />;
  return <DocumentPages title={title} total={doc.pages.length} sizeOf={sizeOf} draw={draw} />;
}

async function drawPage(doc: HangulDocument, { n, holder, width, signal }: PageSpot): Promise<void> {
  const { svg, words } = await doc.draw(n, signal);
  if (signal.aborted) return;
  const url = URL.createObjectURL(new Blob([svg], { type: 'image/svg+xml' }));
  signal.addEventListener('abort', () => URL.revokeObjectURL(url), { once: true });
  const drawing = new Image();
  drawing.className = 'document-page__drawing';
  drawing.alt = '';
  drawing.draggable = false;
  drawing.src = url;
  await drawing.decode();
  if (signal.aborted) return;
  holder.replaceChildren(drawing, wordLayer(words, width / doc.pages[n - 1].width));
}

/** 그림 위에 겹치는 투명한 글 — 고르고 복사하고 찾는다. */
function wordLayer(words: HangulWord[], scale: number): HTMLElement {
  const layer = document.createElement('div');
  layer.className = 'document-page__words';
  layer.style.setProperty('--total-scale-factor', String(scale));
  const pen = document.createElement('canvas').getContext('2d');
  const family = getComputedStyle(document.body).fontFamily;
  let line: number | null = null;
  for (const { text, x, y, w, h } of words) {
    if (line !== null && Math.abs(line - y) > h / 2) layer.append(document.createElement('br'));
    line = y;
    const span = document.createElement('span');
    span.textContent = text;
    span.style.left = `${x * scale}px`;
    span.style.top = `${y * scale}px`;
    span.style.setProperty('--font-height', `${h}px`);
    if (pen !== null) {
      pen.font = `${h}px ${family}`;
      const drawn = pen.measureText(text).width;
      if (drawn > 0) span.style.setProperty('--scale-x', String(w / drawn));
    }
    layer.append(span);
  }
  return layer;
}
