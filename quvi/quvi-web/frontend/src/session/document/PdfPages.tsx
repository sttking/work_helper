import { useCallback, useEffect, useState } from 'react';
import * as pdfjs from 'pdfjs-dist/legacy/build/pdf.mjs';
import type { PDFDocumentProxy } from 'pdfjs-dist/legacy/build/pdf.mjs';
import { t } from '../../i18n';
import { Loading } from '../../components/Loading';
import { broken, locked } from './document';
import { pageMarks, type Mark } from './changes';
import { DocumentPages, type PageSize, type PageSpot } from './DocumentPages';
import type { PartedFile } from './partedFile';
import { PDFJS_PATH } from './pdfjsPath';

pdfjs.GlobalWorkerOptions.workerSrc = `${PDFJS_PATH}/pdf.worker.min.js`;

// 한 쪽의 그림이 가질 화소의 상한 — 남이 만든 문서는 쪽의 크기도 남이 정한다.
const MAX_CANVAS_PIXELS = 16_000_000;
const MAX_IMAGE_PIXELS = 50_000_000;

/**
 * PDF 를 쪽마다 그린다. 링크·양식·문서 안의 스크립트는 붙이지 않는다 — 그림과 고를 수 있는 글뿐이라 문서가 밖을 부르거나 사람을 데려갈
 * 길이 없다.
 */
export default function PdfPages({ title, bytes, before, comparing, onRefused }: {
  title: string; bytes: Uint8Array | PartedFile; before?: Uint8Array | PartedFile; comparing: boolean; onRefused: (e: unknown) => void;
}) {
  const [opened, setOpened] = useState<{ doc: PDFDocumentProxy; first: PageSize } | null>(null);

  useEffect(() => {
    let live = true;
    const task = reading(bytes, (e) => { if (live) onRefused(e); });
    void (async () => {
      try {
        const doc = await task.promise;
        const size = (await doc.getPage(1)).getViewport({ scale: 1 });
        if (live) setOpened({ doc, first: { width: size.width, height: size.height } });
      } catch (e) {
        if (live) onRefused((e as Error)?.name === 'PasswordException' ? locked() : broken());
      }
    })();
    return () => {
      live = false;
      void task.destroy();
    };
  }, [bytes, onRefused]);

  const changes = useChanges(opened?.doc, comparing ? before : undefined);
  const marks = changes === 'failed' ? undefined : changes?.marks;
  const draw = useCallback((spot: PageSpot) => drawPage(opened!.doc, spot, marks?.get(spot.n)), [opened, marks]);
  // 그리기 전에는 첫 쪽의 모양으로 자리를 잡는다.
  const sizeOf = useCallback(() => opened!.first, [opened]);

  if (opened === null) return <Loading center text={t('document.opening')} />;
  const pages = <DocumentPages title={title} total={opened.doc.numPages} sizeOf={sizeOf} draw={draw}
    changes={comparing && changes !== 'failed' ? changes?.pageOf ?? null : undefined} />;
  return (
    <>
      {comparing && changes === 'failed' && <p className="document-note" role="status">{t('document.changes.failed')}</p>}
      {pages}
    </>
  );
}

/** 보는 쪽에 드는 자리만 읽어 준다. */
function inParts(file: PartedFile, onLost: (e: unknown) => void) {
  // worker 로 넘긴 바이트는 이쪽에서 사라진다 — 사본을 준다.
  const parts = new pdfjs.PDFDataRangeTransport(file.length, file.head.slice());
  parts.requestDataRange = (begin: number, end: number) => {
    // 답하지 않으면 pdf.js 는 끝없이 기다린다.
    file.read(begin, end).then((part) => parts.onDataRange(begin, part), onLost);
  };
  return parts;
}

function reading(bytes: Uint8Array | PartedFile, onLost: (e: unknown) => void) {
  return pdfjs.getDocument({
    ...(bytes instanceof Uint8Array ? { data: bytes.slice() }
      : { range: inParts(bytes, onLost), disableAutoFetch: true, disableStream: true }),
    cMapUrl: `${PDFJS_PATH}/cmaps/`,
    cMapPacked: true,
    standardFontDataUrl: `${PDFJS_PATH}/standard_fonts/`,
    wasmUrl: `${PDFJS_PATH}/wasm/`,
    // 콘솔의 CSP 는 wasm 을 돌리지 않는다.
    useWasm: false,
    enableXfa: false,
    maxImageSize: MAX_IMAGE_PIXELS,
  });
}

/** 두 판의 글을 견준 것. 견주지 않거나 아직이면 null, 앞 판을 읽지 못했으면 'failed'. */
function useChanges(doc: PDFDocumentProxy | undefined, before: Uint8Array | PartedFile | undefined) {
  const [changes, setChanges] = useState<ReturnType<typeof pageMarks> | 'failed' | null>(null);
  useEffect(() => {
    setChanges(null);
    if (doc === undefined || before === undefined) return;
    let live = true;
    const task = reading(before, () => { if (live) setChanges('failed'); });
    void (async () => {
      const was = await textsOf(await task.promise);
      const now = await textsOf(doc);
      if (live) setChanges(pageMarks(was, now));
    })().catch(() => { if (live) setChanges('failed'); }).finally(() => void task.destroy());
    return () => {
      live = false;
      void task.destroy();
    };
  }, [doc, before]);
  return changes;
}

/** 쪽마다의 글 조각 — 글 층(TextLayer)이 세우는 차례와 같다. */
async function textsOf(doc: PDFDocumentProxy): Promise<string[][]> {
  const pages: string[][] = [];
  for (let n = 1; n <= doc.numPages; n++) {
    const { items } = await (await doc.getPage(n)).getTextContent();
    pages.push(items.flatMap((item) => ('str' in item ? [item.str] : [])));
  }
  return pages;
}

function mark(divs: HTMLElement[], marks: Mark[]): void {
  // 한 조각의 뒤에서부터 나눠야 앞의 자리가 어긋나지 않는다.
  for (const m of [...marks].reverse()) {
    const text = divs[m.item]?.firstChild;
    if (!(text instanceof Text) || m.to > text.length) continue;
    const el = document.createElement('mark');
    el.className = m.gone ? 'document-mark document-mark--gone' : 'document-mark';
    el.dataset.change = String(m.change);
    if (m.was !== '') el.title = t(m.gone ? 'document.changes.goneHere' : 'document.changes.was', { text: m.was });
    text.splitText(m.to);
    const part = text.splitText(m.from);
    part.replaceWith(el);
    el.append(part);
  }
}

async function drawPage(doc: PDFDocumentProxy, { n, holder, width, signal, sized }: PageSpot, marks?: Mark[]): Promise<void> {
  const page = await doc.getPage(n);
  if (signal.aborted) return;
  const natural = page.getViewport({ scale: 1 });
  sized({ width: natural.width, height: natural.height });
  const scale = width / natural.width;
  const viewport = page.getViewport({ scale });
  const sharp = Math.min(window.devicePixelRatio || 1, 2, Math.sqrt(MAX_CANVAS_PIXELS / (viewport.width * viewport.height)));
  const canvas = document.createElement('canvas');
  canvas.width = Math.max(1, Math.floor(viewport.width * sharp));
  canvas.height = Math.max(1, Math.floor(viewport.height * sharp));
  canvas.className = 'document-page__drawing';
  const drawing = page.render({ canvas, viewport, transform: [sharp, 0, 0, sharp, 0, 0] });
  let stop = () => drawing.cancel();
  signal.addEventListener('abort', () => {
    stop();
    // 떼어 낸 canvas 의 메모리를 바로 돌려받는다.
    canvas.width = 0;
    canvas.height = 0;
  }, { once: true });
  await drawing.promise;
  if (signal.aborted) return;
  const words = document.createElement('div');
  words.className = 'document-page__words';
  words.style.setProperty('--total-scale-factor', String(scale));
  holder.replaceChildren(canvas, words);
  const layer = new pdfjs.TextLayer({ textContentSource: page.streamTextContent(), container: words, viewport });
  stop = () => layer.cancel();
  // 글을 고르지 못해도 그림은 보인다.
  await layer.render().then(() => { if (marks !== undefined) mark(layer.textDivs, marks); }).catch(() => undefined);
}
