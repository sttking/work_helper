import './whiteboardAssets';
import '@excalidraw/excalidraw/index.css';
import './whiteboard.css';
import { CaptureUpdateAction, Excalidraw, MainMenu, restore, serializeAsJSON } from '@excalidraw/excalidraw';
import type { AppState, BinaryFileData, BinaryFiles, ExcalidrawImperativeAPI, ExcalidrawInitialDataState } from '@excalidraw/excalidraw/types';
import type { ExcalidrawElement } from '@excalidraw/excalidraw/element/types';
import { useCallback, useEffect, useRef, useState, useSyncExternalStore, type KeyboardEvent } from 'react';
import { currentLang, t } from '../../i18n';
import { Button } from '../../components/Button';
import { LinkButton } from '../../components/LinkButton';
import { showAlert } from '../../components/Toast';
import { PHONE } from '../../shell/workPane';
import { useTheme } from '../../theme';
import { ApiError } from '../api';
import { describeFailure } from '../failure';
import { boardChanged, boardText, mergeBoards, parseBoard, type Board } from './boardMerge';
import { unsaved } from './unsaved';

/** 읽은 화이트보드 — `version` 은 서버가 말한 그 판이다. */
export interface BoardRead {
  text: string;
  version: string;
}

export interface BoardEdit {
  /** 저장하지 않은 그림을 이 화면이 떠 있는 동안 두는 자리. */
  key: string;
  /** `version` 에서 고친 것을 저장한다 — 그 사이 파일이 바뀌었으면 409 `file.changed` 로 실패한다. */
  save: (text: string, version: string) => Promise<{ version: string; movedTo: Moved | null }>;
  read: () => Promise<BoardRead>;
  /** 이 첨부를 앞서 고쳐 저장한 파일. */
  copy?: { open: () => void };
}

/** 첨부는 그대로 두고 고친 것이 새 파일로 저장됐다. */
interface Moved {
  key: string;
  open: () => void;
}

interface View {
  scrollX: number;
  scrollY: number;
  zoom: AppState['zoom'];
}

/** 어느 판에서 고치고 있는가. */
interface Base {
  board: Board;
  top: Record<string, unknown>;
  version: string;
}

// 다른 파일을 열거나 패널을 닫아도 저장하지 않은 그림은 이 탭에 남는다.
const drafts = new Map<string, { base: Base; mine: Board }>();
const views = new Map<string, View>();

const MAX_TRIES = 5;

function restored(board: Board): Board {
  const { elements, appState, files } = restore(board as unknown as ExcalidrawInitialDataState as never, null, null, { repairBindings: true });
  return structuredClone({ elements, appState: settings(appState), files }) as unknown as Board;
}

function baseOf(read: BoardRead): Base {
  const { top, ...board } = parseBoard(read.text)!;
  return { board: restored(board), top, version: read.version };
}

const settings = ({ viewBackgroundColor, gridSize, gridStep, gridModeEnabled }: Pick<AppState, 'viewBackgroundColor' | 'gridSize' | 'gridStep' | 'gridModeEnabled'>) =>
  ({ viewBackgroundColor, gridSize, gridStep, gridModeEnabled });

const viewOf = ({ scrollX, scrollY, zoom }: AppState): View => ({ scrollX, scrollY, zoom });

// 손이 그리거나 쓰고 있는 도형을 갈아 끼우면 그리던 것이 끊긴다.
const drawing = (s: AppState): boolean =>
  s.cursorButton === 'down' || s.editingTextElement !== null || s.newElement !== null || s.multiElement !== null || s.editingLinearElement !== null;

function usePhone(): boolean {
  return useSyncExternalStore((changed) => {
    const phone = window.matchMedia?.(PHONE);
    phone?.addEventListener('change', changed);
    return () => phone?.removeEventListener('change', changed);
  }, () => window.matchMedia?.(PHONE).matches ?? false);
}

/** 화이트보드 — `edit` 가 있고 휴대폰이 아니면 고쳐 저장하고, 아니면 보기만 한다. */
export default function Whiteboard({ title, read, edit }: { title: string; read: BoardRead; edit?: BoardEdit }) {
  const theme = useTheme();
  const phone = usePhone();
  const editable = edit !== undefined && !phone;
  const [start] = useState(() => {
    const draft = edit && drafts.get(edit.key);
    const base = draft?.base ?? baseOf(read);
    return { base, board: draft?.mine ?? base.board, view: edit && views.get(edit.key), dirty: draft !== undefined };
  });
  const base = useRef(start.base);
  const now = useRef<{ elements: readonly ExcalidrawElement[]; appState: AppState; files: BinaryFiles } | null>(null);
  const api = useRef<ExcalidrawImperativeAPI | null>(null);
  const arrived = useRef<BoardRead | null>(null);
  const checking = useRef<number | undefined>(undefined);
  const saving = useRef(false);
  const [state, setState] = useState<'same' | 'dirty' | 'saving' | 'saved'>(start.dirty ? 'dirty' : 'same');
  const editing = useRef(edit);
  editing.current = edit;
  // 첨부를 저장한 뒤에 그린 것은 새로 놓인 파일의 것이다.
  const moved = useRef<string | null>(null);
  const keyNow = () => moved.current ?? editing.current?.key;

  const light = (): Board | null => now.current && {
    elements: now.current.elements.filter((e) => !e.isDeleted) as unknown as Board['elements'], appState: { ...settings(now.current.appState) }, files: {},
  };
  const mine = useCallback((): Board => {
    const { elements, appState, files } = now.current!;
    const kept = JSON.parse(serializeAsJSON(elements, appState, files, 'local')) as Board;
    return { elements: kept.elements, appState: kept.appState, files: kept.files };
  }, []);

  const check = useCallback(() => {
    const board = light();
    const key = keyNow();
    if (board === null || key === undefined) return;
    const dirty = boardChanged(base.current.board, board);
    if (dirty) unsaved.add(key);
    else unsaved.delete(key);
    if (!saving.current) setState((was) => (dirty ? 'dirty' : was === 'saved' ? 'saved' : 'same'));
  }, []);

  /** 새로 읽은 판을 지금 그림에 모은다. */
  const take = useCallback((next: BoardRead): number => {
    arrived.current = null;
    if (next.version === base.current.version) return 0;
    const theirs = baseOf(next);
    const { board, conflicts } = mergeBoards(base.current.board, mine(), theirs.board);
    base.current = theirs;
    api.current!.addFiles(Object.values(theirs.board.files) as BinaryFileData[]);
    api.current!.updateScene({
      elements: board.elements as unknown as ExcalidrawElement[], appState: board.appState as unknown as AppState, captureUpdate: CaptureUpdateAction.NEVER,
    });
    // onChange 는 나중에 온다 — 그 전에 저장하면 모으기 전의 그림이 방금 읽은 판을 덮는다.
    now.current = {
      elements: api.current!.getSceneElementsIncludingDeleted(), appState: { ...now.current!.appState, ...board.appState }, files: api.current!.getFiles(),
    };
    check();
    return conflicts;
  }, [check, mine]);

  const onChange = (elements: readonly ExcalidrawElement[], appState: AppState, files: BinaryFiles) => {
    const first = now.current === null;
    if (appState.isLoading) return;
    now.current = { elements, appState, files };
    if (first && start.view === undefined && elements.length > 0) api.current?.scrollToContent(elements, { fitToContent: true });
    if (arrived.current !== null && !drawing(appState)) {
      const next = arrived.current;
      arrived.current = null;
      // onChange 안에서 장면을 갈면 그 부름이 겹친다.
      queueMicrotask(() => { if (api.current) told(take(next)); });
    }
    window.clearTimeout(checking.current);
    checking.current = window.setTimeout(check, 150);
  };

  useEffect(() => {
    if (read.version === base.current.version) return;
    if (now.current === null || drawing(now.current.appState)) arrived.current = read;
    else told(take(read));
  }, [read, take]);

  /** 보던 자리와 저장하지 않은 그림을 다음에 열 때까지 둔다. */
  const leave = useCallback(() => {
    const key = keyNow();
    const board = light();
    if (key === undefined || board === null) return;
    views.set(key, viewOf(now.current!.appState));
    if (boardChanged(base.current.board, board)) {
      drafts.set(key, { base: base.current, mine: mine() });
      unsaved.add(key);
    } else {
      drafts.delete(key);
      unsaved.delete(key);
    }
  }, [mine]);

  useEffect(() => () => {
    window.clearTimeout(checking.current);
    leave();
  }, [leave]);

  const save = async () => {
    if (!edit || saving.current || now.current === null) return;
    // 쓰던 글은 칸을 떠나야 도형이 된다.
    if (document.activeElement instanceof HTMLElement) document.activeElement.blur();
    saving.current = true;
    setState('saving');
    let conflicts = 0;
    try {
      for (let tries = 1; ; tries++) {
        const board = mine();
        try {
          const kept = await edit.save(boardText(base.current.top, board), base.current.version);
          base.current = { ...base.current, board, version: kept.version };
          drafts.delete(edit.key);
          saving.current = false;
          setState('saved');
          check();
          if (conflicts > 0) showAlert(t('whiteboard.savedOver', { count: conflicts }), 'warning');
          if (kept.movedTo !== null) {
            unsaved.delete(edit.key);
            moved.current = kept.movedTo.key;
            leave();
            kept.movedTo.open();
          }
          return;
        } catch (e) {
          if (!(e instanceof ApiError && e.code === 'file.changed') || tries === MAX_TRIES) throw e;
          conflicts += take(await edit.read());
        }
      }
    } catch (e) {
      saving.current = false;
      check();
      showAlert(t('whiteboard.failed', { reason: describeFailure(e) }), 'error');
    }
  };

  const onKeyDownCapture = (e: KeyboardEvent) => {
    if (!editable || !(e.ctrlKey || e.metaKey) || e.shiftKey || e.altKey || e.key.toLowerCase() !== 's') return;
    e.preventDefault();
    e.stopPropagation();
    void save();
  };

  return (
    <div className="document-view whiteboard" data-testid="document-whiteboard" onKeyDownCapture={onKeyDownCapture}>
      {edit && phone && <p className="document-note">{t('whiteboard.phone')}</p>}
      {editable && (
        <div className="document-bar">
          <span className="document-bar__at" role="status" data-testid="whiteboard-state">
            {state === 'dirty' ? t('whiteboard.dirty') : state === 'saved' ? t('whiteboard.saved') : ''}
            {state === 'same' && edit.copy && <>{t('whiteboard.copy')} <LinkButton onClick={edit.copy.open}>{t('whiteboard.copy.open')}</LinkButton></>}
          </span>
          <Button variant="secondary" size="sm" busy={state === 'saving'} disabled={state !== 'dirty'} onClick={() => void save()} data-testid="whiteboard-save">
            {t('whiteboard.save')}
          </Button>
        </div>
      )}
      <div className="whiteboard__board" role="region" aria-label={title} data-takes-files={editable ? 'image/' : undefined}>
        <Excalidraw
          excalidrawAPI={(given) => { api.current = given; }}
          initialData={{ elements: start.board.elements, appState: { ...start.board.appState, ...start.view }, files: start.board.files } as unknown as ExcalidrawInitialDataState}
          onChange={onChange}
          viewModeEnabled={!editable}
          langCode={currentLang() === 'ko' ? 'ko-KR' : 'en'}
          theme={theme}
          name={title.replace(/\.excalidraw$/i, '')}
          aiEnabled={false}
          validateEmbeddable={false}
          UIOptions={{ canvasActions: { loadScene: false, saveToActiveFile: false, export: false, toggleTheme: false } }}
        >
          <MainMenu>
            <MainMenu.DefaultItems.SearchMenu />
            <MainMenu.DefaultItems.SaveAsImage />
            {editable && <MainMenu.DefaultItems.ClearCanvas />}
            {editable && <MainMenu.Separator />}
            {editable && <MainMenu.DefaultItems.ChangeCanvasBackground />}
          </MainMenu>
        </Excalidraw>
      </div>
    </div>
  );
}

function told(conflicts: number): void {
  if (conflicts > 0) showAlert(t('whiteboard.both', { count: conflicts }), 'warning');
}
