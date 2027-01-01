import { useCallback, useEffect, useRef, useSyncExternalStore } from 'react';
import { coversWith, monitorCovered as onMonitor, monitorOffered as fullscreenOffered } from '../screen/monitor';
import { subscribe, swapSearch } from '../shell/router';

/** How an app's screen stands: beside the sidebar, alone in the browser window, or alone on the whole monitor. */
export type AppView = 'normal' | 'fill' | 'fullscreen';

const PARAM = 'view';

export function appViewOf(value: unknown): AppView {
  return value === 'fill' || value === 'fullscreen' ? value : 'normal';
}

/** The app's console address that opens it in `view` — the view rides in the query, so a link and a refresh keep it. */
export function withAppView(path: string, view: AppView): string {
  return view === 'normal' ? path : `${path}?${PARAM}=${view}`;
}

function searchWith(view: AppView): string {
  const params = new URLSearchParams(window.location.search);
  if (view === 'normal') params.delete(PARAM);
  else params.set(PARAM, view);
  const search = params.toString();
  return search === '' ? '' : `?${search}`;
}

const viewInAddress = () => appViewOf(new URLSearchParams(window.location.search).get(PARAM));

function subscribeMonitor(listener: () => void): () => void {
  document.addEventListener('fullscreenchange', listener);
  return () => document.removeEventListener('fullscreenchange', listener);
}

// How often an armed screen looks for a press made inside the app: the frame tells this page nothing of it, but the press
// lets this page open the full screen too.
const PRESS_LOOK_MS = 200;

export interface AppViewControl {
  /** What stands now: `fullscreen` only while the monitor is really covered. */
  view: AppView;
  fullscreenOffered: boolean;
  /** Call from the person's own press — a browser opens the full screen for nothing else. */
  show: (next: AppView) => void;
}

/**
 * The view of the app on the screen. An address that asks for the full screen stands filling the window until the person's
 * first press anywhere but on `controls`, which opens it. Esc or the browser's own way out of the full screen goes back to
 * the view it was opened from. Leaving the app's screen leaves the full screen.
 */
export function useAppView(frame: { readonly current: HTMLIFrameElement | null }, controls: { readonly current: HTMLElement | null }): AppViewControl {
  const asked = useSyncExternalStore(subscribe, viewInAddress);
  const covered = useSyncExternalStore(subscribeMonitor, onMonitor);
  const offered = fullscreenOffered();
  const view: AppView = asked === 'fullscreen' && !covered ? 'fill' : asked;
  const armed = asked === 'fullscreen' && !covered && offered;
  const back = useRef<AppView>('fill');
  const opening = useRef(false);
  const mounted = useRef(true);

  const open = useCallback(() => {
    if (opening.current) return;
    opening.current = true;
    // The whole document, not the app's frame: a dialog, a toast or the voice's state outside the element shown would not be drawn.
    document.documentElement.requestFullscreen().then(
      () => {
        if (mounted.current) swapSearch(searchWith('fullscreen'));
        else void document.exitFullscreen().catch(() => undefined);
      },
      () => { if (mounted.current) swapSearch(searchWith('fill')); },
    ).finally(() => { opening.current = false; });
  }, []);

  // On the person's words the page has it already.
  useEffect(() => coversWith(() => {
    back.current = viewInAddress() === 'normal' ? 'normal' : 'fill';
    swapSearch(searchWith('fullscreen'));
  }), []);

  const show = useCallback((next: AppView) => {
    if (next === 'fullscreen' && fullscreenOffered()) {
      back.current = viewInAddress() === 'normal' ? 'normal' : 'fill';
      open();
      return;
    }
    swapSearch(searchWith(next === 'fullscreen' ? 'fill' : next));
    if (onMonitor()) void document.exitFullscreen().catch(() => undefined);
  }, [open]);

  useEffect(() => {
    const left = () => { if (!onMonitor() && viewInAddress() === 'fullscreen') swapSearch(searchWith(back.current)); };
    document.addEventListener('fullscreenchange', left);
    return () => document.removeEventListener('fullscreenchange', left);
  }, []);

  useEffect(() => {
    if (!armed) return;
    const press = (e: Event) => {
      if (e instanceof KeyboardEvent && e.key === 'Escape') return;
      if (!controls.current?.contains(e.target as Node)) open();
    };
    const look = window.setInterval(() => {
      if (document.activeElement === frame.current && navigator.userActivation?.isActive) open();
    }, PRESS_LOOK_MS);
    document.addEventListener('click', press);
    document.addEventListener('keydown', press);
    return () => {
      window.clearInterval(look);
      document.removeEventListener('click', press);
      document.removeEventListener('keydown', press);
    };
  }, [armed, open, frame, controls]);

  useEffect(() => {
    if (view === 'normal') return;
    // In the full screen Esc is the browser's own. A dialog or a menu that took the key has prevented it.
    const leave = (e: KeyboardEvent) => { if (e.key === 'Escape' && !e.defaultPrevented && !onMonitor()) show('normal'); };
    document.addEventListener('keydown', leave);
    return () => document.removeEventListener('keydown', leave);
  }, [view, show]);

  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      if (onMonitor()) void document.exitFullscreen().catch(() => undefined);
    };
  }, []);

  return { view, fullscreenOffered: offered, show };
}
