// The Canvas of the conversation on this page, worked on the person's words without the agent. The conversation says how, since it holds the
// tabs; on every other screen there is none.

import { isClosedToAgents } from './closed';

export const SCROLL_TO = ['up', 'down', 'top', 'bottom'] as const;
export const CANVAS_ACTIONS = ['open', 'close', 'show_tab', 'close_tab', 'scroll'] as const;
export type CanvasAction = (typeof CANVAS_ACTIONS)[number];
export type ScrollTo = (typeof SCROLL_TO)[number];

/** `files`: what stands in the conversation and opens in the Canvas, the newest first; told when no tab was found. */
export interface CanvasStands { open: boolean; tabs: string[]; front?: string; files?: string[] }
/**
 * `outcome` is read from the screen after the step. `there`: it stood so already. `asks`: the person is asked whether to lose what they wrote.
 * `closed` and `at-end` are of `scroll`: the panel is not on the screen, and there is nothing further that way.
 */
export interface CanvasDid extends CanvasStands { outcome: 'ok' | 'there' | 'stayed' | 'asks' | 'none' | 'several' | 'nothing-open' | 'closed' | 'at-end' }
/** `words`: the name of a tab, and of `scroll` the way. */
type Work = (action: CanvasAction, words: string) => Promise<CanvasDid>;

let work: Work | null = null;

/** Until the returned is called. */
export function offerCanvas(how: Work): () => void {
  work = how;
  return () => { if (work === how) work = null; };
}

/** What the tab in front, or the panel beside a room, draws: a page in a frame of its own, else what the console drew itself. */
export type CanvasShown = { name: string; frame: HTMLIFrameElement } | { name: string; view: HTMLElement };

/** Null when no file, report or answer is before the person there; the SQL editor is told with the screen. */
export function canvasShown(): CanvasShown | null {
  if (document.querySelector('[aria-modal="true"]')) return null;
  const view = document.querySelector<HTMLElement>('.workspace-view.active[data-canvas], [data-beside]');
  const at = view?.getBoundingClientRect();
  if (!view || isClosedToAgents(view) || !at || at.height === 0 || at.width === 0 || at.left >= window.innerWidth || at.top >= window.innerHeight) return null;
  const name = (view.dataset.canvas ?? view.dataset.beside)!;
  const frame = [...view.querySelectorAll('iframe')].find((one) => one.style.display !== 'none');
  return frame ? { name, frame } : { name, view };
}

/** Null when no conversation stands on this page. `held`: a dialog is answered first. */
export async function workCanvas(action: CanvasAction, words = ''): Promise<CanvasDid | 'held' | null> {
  if (!work) return null;
  if (document.querySelector('[aria-modal="true"]')) return 'held';
  return work(action, words);
}
