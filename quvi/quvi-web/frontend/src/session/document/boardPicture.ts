import './whiteboardAssets';
import { exportToBlob, restore } from '@excalidraw/excalidraw';
import type { ExcalidrawInitialDataState } from '@excalidraw/excalidraw/types';
import { parseBoard } from './boardMerge';

// 답 하나에 실리는 글(LOOK_LIMITS.maxChars) 안에 들어가야 한다 — base64 는 바이트의 4/3 이다.
const MAX_BYTES = 600_000;
const SIDES = [1600, 1100, 750];

/** 저장된 화이트보드 전체를 PNG 로 그린 base64. */
export async function boardPicture(text: string): Promise<string> {
  const board = parseBoard(text);
  if (board === null) throw new Error('not a whiteboard');
  const { elements, appState, files } = restore(board as unknown as ExcalidrawInitialDataState as never, null, null, { repairBindings: true });
  for (const side of SIDES) {
    const blob = await exportToBlob({
      elements: elements as never, files, mimeType: 'image/png', exportPadding: 16,
      appState: { ...appState, exportBackground: true, exportWithDarkMode: false, exportEmbedScene: false },
      getDimensions: (width: number, height: number) => {
        const scale = Math.min(2, side / Math.max(width, height));
        return { width: width * scale, height: height * scale, scale };
      },
    });
    if (blob.size <= MAX_BYTES) return base64(blob);
  }
  throw new Error('too large');
}

async function base64(blob: Blob): Promise<string> {
  const address = await new Promise<string>((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = () => reject(reader.error);
    reader.readAsDataURL(blob);
  });
  return address.slice(address.indexOf(',') + 1);
}
