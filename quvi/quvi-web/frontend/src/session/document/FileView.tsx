import './document.css';
import { lazy, Suspense, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { t } from '../../i18n';
import { extLabel, formatSize } from '../../components/AttachmentChip';
import { Button } from '../../components/Button';
import { EmptyState } from '../../components/EmptyState';
import { Loading } from '../../components/Loading';
import { showAlert } from '../../components/Toast';
import { AnswerText } from '../answer/AnswerText';
import { fileTitle } from '../ResultFile';
import { noPlayer, noViewer, readShown, whyNot, type FileReads, type Shown } from './document';
import { ChangeBar, useChangeSteps } from './ChangeBar';
import { linesOf } from './changes';
import { FileCopyBar, selectInside } from './copying';
import { SheetBook } from './SheetBook';
import { isWhiteboard } from './boardMerge';
import type { BoardEdit } from './Whiteboard';

// pdf.js 는 문서를 처음 열 때만 받는다.
const PdfPages = lazy(() => import('./PdfPages'));
const HangulPages = lazy(() => import('./HangulPages'));
const Whiteboard = lazy(() => import('./Whiteboard'));

interface Props {
  name: string;
  size?: number;
  /** 어느 파일인가 — 바뀌면 다시 읽는다. */
  source: string;
  /** 같은 파일의 몇 번째 판인가 — 바뀌면 다시 읽는다. */
  loads?: string;
  reads: FileReads;
  /** 견줄 앞 판 — 있으면 다른 곳을 표시한다. */
  before?: { name: string; reads: FileReads };
  onDownload: () => void;
  /** 화이트보드를 고쳐 저장하는 길 — 없으면 보기만 한다. */
  edit?: BoardEdit;
}

/** 파일 하나를 그 자리에 그린다 — 대화의 Canvas 와 방의 오른쪽 판이 함께 쓴다. 그릴 수 없으면 이름·크기와 까닭, 내려받기가 선다. */
export function FileView({ source, loads = '', ...rest }: Props) {
  // 화이트보드는 서 있는 채로 새 판을 받는다 — 새로 세우면 고치던 것이 사라진다.
  return <File key={isWhiteboard(rest.name) ? source : `${source}#${loads}`} loads={loads} {...rest} />;
}

/** 여기서 볼 수 없는 파일. */
export function FileRefused({ name, size, reason, onDownload }: Pick<Props, 'name' | 'size' | 'onDownload'> & { reason: string }) {
  const title = fileTitle(name);
  return (
    <EmptyState className="document-refused" role="alert" data-testid="document-refused">
      <b className="document-refused__name">{title}</b>
      <span>{[extLabel(title), formatSize(size)].filter(Boolean).join(' · ')}</span>
      <p>{reason}</p>
      <Button variant="secondary" size="sm" onClick={onDownload}>{t('session.picture.download')}</Button>
    </EmptyState>
  );
}

function File({ name, size, loads, reads, before, onDownload, edit }: Omit<Props, 'source'>) {
  const [shown, setShown] = useState<Shown | null>(null);
  const [refused, setRefused] = useState<string | null>(null);
  const readNow = useRef({ name, reads });
  readNow.current = { name, reads };
  const title = fileTitle(name);

  const refuse = useCallback((e: unknown) => setRefused(whyNot(e)), []);
  const standing = useRef(false);

  useEffect(() => {
    let live = true;
    readShown(readNow.current.name, readNow.current.reads)
      .then((got) => {
        if (!live) return;
        standing.current = true;
        setShown(got);
      }, (e: unknown) => {
        if (!live) return;
        // 이미 그린 화이트보드에는 저장하지 않은 것이 있을 수 있다.
        if (standing.current) showAlert(whyNot(e), 'error');
        else refuse(e);
      });
    return () => { live = false; };
  }, [refuse, loads]);

  const prior = usePrior(before);

  if (refused !== null) return <FileRefused name={name} size={size} reason={refused} onDownload={onDownload} />;
  const opening = <Loading center text={t('document.opening')} />;
  if (shown === null) return opening;
  if (shown.kind === 'whiteboard') return <Suspense fallback={opening}><Whiteboard title={title} read={shown.board} edit={edit} /></Suspense>;
  // 앞 판이 다른 모양으로 읽히면(쪽과 글만) 견줄 수 없다.
  if (prior === 'failed' || (prior !== null && prior.kind !== shown.kind && !(isText(shown) && isText(prior)))) {
    return (
      <div className="document-view">
        <p className="document-note" role="status">{t('document.changes.failed')}</p>
        <Drawn shown={shown} title={title} refuse={refuse} />
      </div>
    );
  }
  if (prior !== null && isText(shown) && isText(prior)) return <ChangedText title={title} before={prior} after={shown} />;
  return <Drawn shown={shown} title={title} refuse={refuse} before={prior ?? undefined} comparing={before !== undefined} />;
}

const isText = (shown: Shown): shown is Extract<Shown, { text: string }> => 'text' in shown;

/** 앞 판의 읽은 내용 — 견주지 않거나 읽는 중이면 null. */
function usePrior(before: Props['before']): Shown | 'failed' | null {
  const [prior, setPrior] = useState<Shown | 'failed' | null>(null);
  const reads = useRef(before);
  reads.current = before;
  const name = before?.name;
  useEffect(() => {
    setPrior(null);
    if (name === undefined) return;
    let live = true;
    readShown(name, reads.current!.reads).then((got) => { if (live) setPrior(got); }, () => { if (live) setPrior('failed'); });
    return () => { live = false; };
  }, [name]);
  return name === undefined ? null : prior;
}

/** 읽은 파일을 제 형식대로. `before` 는 같은 형식일 때만 견준다. */
function Drawn({ shown, title, refuse, before, comparing = false }: {
  shown: Exclude<Shown, { kind: 'whiteboard' }>; title: string; refuse: (e: unknown) => void; before?: Shown; comparing?: boolean;
}) {
  const opening = <Loading center text={t('document.opening')} />;
  switch (shown.kind) {
    case 'pdf':
      return (
        <div className="document-view">
          {shown.missingFonts !== undefined && <p className="document-note" data-testid="document-note">{t('document.fonts', { fonts: shown.missingFonts.join(', ') })}</p>}
          <Suspense fallback={opening}>
            <PdfPages title={title} bytes={shown.bytes} onRefused={refuse} comparing={comparing} before={before?.kind === 'pdf' ? before.bytes : undefined} />
          </Suspense>
        </div>
      );
    case 'hangul':
      return <Suspense fallback={opening}><HangulPages title={title} bytes={shown.bytes} onRefused={refuse} /></Suspense>;
    case 'sheets':
      return <SheetBook title={title} sheets={shown.sheets} styles={shown.styles} source={shown.source} before={before?.kind === 'sheets' ? before.sheets : undefined} />;
    case 'picture':
      return <Picture title={title} blob={shown.blob} reduced={shown.reduced} onRefused={() => refuse(noViewer())} />;
    case 'media':
      return <Media title={title} blob={shown.blob} moving={shown.moving} onRefused={() => refuse(noPlayer())} />;
    case 'page':
      // allow-scripts 만 — same-origin 을 주면 이 화면의 저장소·DOM 이 열린다.
      return (
        <div className="document-view">
          {shown.leftOut !== undefined && shown.leftOut > 0 && <p className="document-note" data-testid="document-note">{t('document.page.leftOut', { count: shown.leftOut })}</p>}
          <iframe className="document-frame" sandbox="allow-scripts" title={title} src={shown.path} data-testid="document-frame" />
        </div>
      );
    case 'archive':
      return <Archive title={title} {...shown} />;
    case 'markdown':
      return (
        <div className="document-view" data-testid="document-markdown">
          <Cut text={shown.text} cut={shown.cut} />
          <FileCopyBar title={title} text={shown.text} cut={shown.cut} />
          <div className="document-markdown" tabIndex={0} role="region" aria-label={title} onKeyDown={(e) => selectInside(e)}><AnswerText text={shown.text} settled pictures={false} /></div>
        </div>
      );
    case 'plain':
      return (
        <div className="document-view" data-testid="document-plain">
          <Cut text={shown.text} cut={shown.cut} />
          <FileCopyBar title={title} text={shown.text} cut={shown.cut} />
          <pre className="document-text document-text--plain" tabIndex={0} role="region" aria-label={title} onKeyDown={(e) => selectInside(e)}>{shown.text}</pre>
        </div>
      );
    case 'text':
      return (
        <div className="document-view" data-testid="document-text">
          <p className="document-note">{t(shown.cut ? 'document.textOnly.cut' : 'document.textOnly')}</p>
          <FileCopyBar title={title} text={shown.text} cut={shown.cut} />
          <pre className="document-text" tabIndex={0} role="region" aria-label={title} onKeyDown={(e) => selectInside(e)}>{shown.text}</pre>
        </div>
      );
  }
}

/** 줄로 견준 글 — 지워진 줄은 있던 자리에 줄을 그어 보인다. */
function ChangedText({ title, before, after }: { title: string; before: { text: string; cut?: boolean }; after: { text: string; cut?: boolean } }) {
  const { lines, count } = useMemo(() => linesOf(before, after), [before, after]);
  const area = useRef<HTMLDivElement>(null);
  const { at, setAt } = useChangeSteps(area, count);
  return (
    <div className="document-view" data-testid="document-compared">
      <ChangeBar count={count} at={at} onGo={setAt} partial={before.cut || after.cut} />
      {after.cut && <p className="document-note">{t('document.cut')}</p>}
      <FileCopyBar title={title} text={after.text} cut={after.cut} />
      <div ref={area} className="document-text document-text--plain" tabIndex={0} role="region" aria-label={title} onKeyDown={(e) => selectInside(e)}>
        {lines.map((line, i) => {
          const Line = line.kind === 'added' ? 'ins' : line.kind === 'removed' ? 'del' : 'div';
          return <Line key={i} className="document-line" data-change={line.change}>{line.text || ' '}</Line>;
        })}
      </div>
    </div>
  );
}

/** 앞부분만이거나 빈 파일이면 그렇다고 한다. */
function Cut({ text, cut }: { text: string; cut: boolean }) {
  if (!cut && text !== '') return null;
  return <p className="document-note" data-testid="document-note">{t(cut ? 'document.cut' : 'document.empty')}</p>;
}

/** 묶음 파일 — 든 것의 이름과 크기. */
function Archive({ title, entries, files, locked }: Pick<Extract<Shown, { kind: 'archive' }>, 'entries' | 'files' | 'locked'> & { title: string }) {
  return (
    <div className="document-view" data-testid="document-archive">
      <p className="document-note">
        {[t('document.archive.files', { count: files }), entries.length < files && t('document.archive.more', { count: entries.length }), locked && t('document.archive.locked')].filter(Boolean).join(' ')}
      </p>
      <div className="document-sheet" tabIndex={0} role="region" aria-label={title} onKeyDown={(e) => selectInside(e)}>
        <table className="document-archive">
          <thead><tr><th scope="col">{t('document.archive.name')}</th><th scope="col">{t('document.archive.size')}</th></tr></thead>
          <tbody>{entries.map((e, i) => <tr key={i}><td>{e.name}</td><td>{formatSize(e.size)}</td></tr>)}</tbody>
        </table>
      </div>
    </div>
  );
}

function useObjectUrl(blob: Blob): string | null {
  const [url, setUrl] = useState<string | null>(null);
  useEffect(() => {
    const made = URL.createObjectURL(blob);
    setUrl(made);
    return () => URL.revokeObjectURL(made);
  }, [blob]);
  return url;
}

function Picture({ title, blob, reduced, onRefused }: { title: string; blob: Blob; reduced?: boolean; onRefused: () => void }) {
  const url = useObjectUrl(blob);
  const picture = <div className="document-picture" data-testid="document-picture">{url !== null && <img src={url} alt={title} onError={onRefused} />}</div>;
  if (!reduced) return picture;
  return <div className="document-view"><p className="document-note">{t('document.reduced')}</p>{picture}</div>;
}

/** 저절로 틀지 않는다. 그림을 풀지 못하는 브라우저는 아무 말 없이 빈 자리에 소리만 낸다 — 그것을 말한다. */
function Media({ title, blob, moving, onRefused }: { title: string; blob: Blob; moving: boolean; onRefused: () => void }) {
  const url = useObjectUrl(blob);
  const [blank, setBlank] = useState(false);
  const Player = blob.type.startsWith('audio/') ? 'audio' : 'video';
  return (
    <div className="document-view">
      {blank && <p className="document-note" role="status">{t('document.soundOnly')}</p>}
      <div className="document-picture" data-testid="document-media">
        {url !== null && (
          <Player
            src={url}
            controls
            playsInline
            preload="metadata"
            aria-label={title}
            onError={onRefused}
            onLoadedMetadata={(e) => setBlank(moving && (e.currentTarget as HTMLVideoElement).videoWidth === 0)}
          />
        )}
      </div>
    </div>
  );
}
