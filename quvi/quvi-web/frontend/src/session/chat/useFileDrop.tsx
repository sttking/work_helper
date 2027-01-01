import { useEffect, useRef, useState, type CSSProperties, type ReactNode, type RefObject } from 'react';
import { createPortal } from 'react-dom';
import { t } from '../../i18n';
import { carriesFiles } from './attachments';
import { FRAME_FILE_DRAG } from './frameFileDrag';

/**
 * Dragging over the page's own edge and over the seam between elements look alike in Safari, and on Linux the pointer moves once more
 * just before the drop — either counts once no drag or drop follows it.
 */
const LEFT_MS = 100;

function keptByPlace(at: Element, data: DataTransfer | null): boolean {
  const kind = at.closest<HTMLElement>('[data-takes-files]')?.dataset.takesFiles;
  if (kind === undefined || kind === 'true') return kind === 'true';
  const files = Array.from(data?.items ?? []).filter((item) => item.kind === 'file');
  return files.length > 0 && files.every((file) => file.type.startsWith(kind));
}

/**
 * Files dropped anywhere on the conversation's screen (`.cv` — the conversation and what stands beside it, not the rail or the
 * work pane) attach as if dropped on the input. Returns what shows it while they are dragged.
 *
 * A place on the screen that takes files itself keeps them by standing under `data-takes-files` — with a value such as `image/`, only when
 * every file is of that kind. Its `preventDefault()` would not tell: the
 * SQL editor calls that on every drag, whatever it carries.
 */
export function useFileDrop(enabled: boolean, input: RefObject<HTMLElement | null>, onFiles: (files: File[]) => void): ReactNode {
  const [over, setOver] = useState<CSSProperties | null>(null);
  const take = useRef(onFiles);
  useEffect(() => { take.current = onFiles; });

  useEffect(() => {
    const screen = input.current?.closest<HTMLElement>('.cv');
    if (!enabled || !screen) return;
    let offered = false;
    let left: number | undefined;

    const offer = (next: boolean) => {
      if (offered === next) return;
      offered = next;
      const at = next ? screen.getBoundingClientRect() : null;
      setOver(at && { top: at.top, left: at.left, width: at.width, height: at.height });
    };
    const stay = () => {
      window.clearTimeout(left);
      left = undefined;
    };
    // A frame keeps the drag's events to itself, so while files are dragged the pointer passes through every frame of the screen.
    const dragging = () => {
      stay();
      screen.dataset.fileDrag = 'true';
    };
    const end = () => {
      stay();
      delete screen.dataset.fileDrag;
      offer(false);
    };

    // The parts under the pointer do not hear of files that are the conversation's.
    const keep = (e: DragEvent) => {
      e.preventDefault();
      e.stopPropagation();
    };
    const onDrag = (e: DragEvent) => {
      if (!carriesFiles(e.dataTransfer)) return;
      dragging();
      // Firefox names the text itself, not the element it stands in.
      const at = e.target instanceof Element ? e.target : e.target instanceof Node ? e.target.parentElement : null;
      const here = at !== null && screen.contains(at) && !keptByPlace(at, e.dataTransfer);
      if (here) keep(e);
      offer(here);
    };
    const onLeave = (e: DragEvent) => {
      if (e.relatedTarget) return;
      stay();
      left = window.setTimeout(end, LEFT_MS);
    };
    // No pointer moves during a drag: one that does means it ended, with a drop or without a word.
    const onPointerMove = () => { left ??= window.setTimeout(end, LEFT_MS); };
    const onDrop = (e: DragEvent) => {
      if (!offered || !carriesFiles(e.dataTransfer)) return;
      keep(e);
      const files = Array.from(e.dataTransfer?.files ?? []);
      if (files.length > 0) take.current(files);
    };
    // The canvas often reaches the window's edge: a drag that comes in right over it is told only to the page inside.
    const onMessage = (e: MessageEvent) => {
      if ((e.data as { type?: unknown } | null)?.type !== FRAME_FILE_DRAG) return;
      if (Array.from(screen.querySelectorAll('iframe')).some((frame) => frame.contentWindow === e.source)) dragging();
    };
    const onAnyDrop = () => { stay(); left = window.setTimeout(end, 0); };
    document.addEventListener('dragenter', onDrag, true);
    document.addEventListener('dragover', onDrag, true);
    document.addEventListener('dragleave', onLeave, true);
    document.addEventListener('drop', onDrop, true);
    window.addEventListener('drop', onAnyDrop, true);
    window.addEventListener('dragend', end, true);
    window.addEventListener('pointermove', onPointerMove, true);
    window.addEventListener('message', onMessage);
    return () => {
      end();
      document.removeEventListener('dragenter', onDrag, true);
      document.removeEventListener('dragover', onDrag, true);
      document.removeEventListener('dragleave', onLeave, true);
      document.removeEventListener('drop', onDrop, true);
      window.removeEventListener('drop', onAnyDrop, true);
      window.removeEventListener('dragend', end, true);
      window.removeEventListener('pointermove', onPointerMove, true);
      window.removeEventListener('message', onMessage);
    };
  }, [enabled, input]);

  return over && createPortal(<div className="attachment-drop" style={over} data-testid="file-drop"><span><b>{t('session.attach.dropHere')}</b></span></div>, document.body);
}
