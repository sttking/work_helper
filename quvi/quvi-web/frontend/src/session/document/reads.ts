import { handCanvasFrame, readAttachedPage, readCanvas, readFile, readPreview } from '../api';
import { lockedDocument } from '../canvas/canvas-iframe';
import type { FileReads } from './document';
import { isCanvasPage } from './document';

/** 대화의 작업 공간에 있는 파일을 읽는 길 — 보는 사람의 권한으로. */
export const sessionFileReads = (id: string, name: string): FileReads => ({
  content: () => readFile(id, name),
  preview: (range) => readPreview(id, name, range),
  frame: async () => {
    if (isCanvasPage(name)) return { path: await handCanvasFrame(id, lockedDocument(await readCanvas(id, name))) };
    const { html, leftOut } = await readAttachedPage(id, name);
    return { path: await handCanvasFrame(id, lockedDocument(html)), leftOut };
  },
});
