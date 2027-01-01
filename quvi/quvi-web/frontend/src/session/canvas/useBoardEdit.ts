import { useEffect, useMemo, useRef, useState } from 'react';
import { listFiles, saveEditedFile } from '../api';
import { isEarlier } from '../document/changes';
import { readShown, unavailable } from '../document/document';
import { sessionFileReads } from '../document/reads';
import { isWhiteboard } from '../document/boardMerge';
import type { BoardEdit } from '../document/Whiteboard';
import type { CanvasState } from './CanvasPane';
import type { CanvasTab } from './tabs';

/** 열린 화이트보드를 고쳐 저장하는 길 — 이 대화의 파일이고 앞 판이 아닐 때만 있다. */
export function useBoardEdit(canvas: CanvasState, tab: CanvasTab): BoardEdit | undefined {
  const { sessionId } = canvas;
  const name = tab.owner === sessionId && isWhiteboard(tab.name) && !isEarlier(tab.name) ? tab.name : null;
  const attached = name !== null && !name.startsWith('outputs/');
  const [copy, setCopy] = useState<string | null>(null);
  const now = useRef({ canvas, tab });
  now.current = { canvas, tab };

  useEffect(() => {
    setCopy(null);
    if (!attached) return;
    const changed = `outputs/${name.split('/').pop()}`;
    let live = true;
    // 못 읽으면 알리는 줄이 없을 뿐이다.
    listFiles(sessionId).then((files) => { if (live && files.some((f) => f.name === changed)) setCopy(changed); }, () => undefined);
    return () => { live = false; };
  }, [sessionId, name, attached]);

  return useMemo(() => {
    if (name === null) return undefined;
    const keyOf = (file: string) => `${sessionId}/${file}`;
    return {
      key: keyOf(name),
      save: async (text, version) => {
        const saved = await saveEditedFile(sessionId, name, version, text);
        return { version: saved.version, movedTo: saved.name === name ? null : { key: keyOf(saved.name), open: () => now.current.canvas.moveTo(now.current.tab.key, saved.name) } };
      },
      read: async () => {
        const shown = await readShown(name, sessionFileReads(sessionId, name));
        if (shown.kind !== 'whiteboard') throw unavailable();
        return shown.board;
      },
      copy: copy === null ? undefined : { open: () => now.current.canvas.openFile(copy) },
    };
  }, [sessionId, name, copy]);
}
