import { useEffect, useRef, useState } from 'react';
import { remotePicker } from '../../desktop/api';
import { getRemoteDirs, SESSION_CHANGED, type RemoteDir } from '../api';

/**
 * The desktop app's own 원격 서버 picker, opened from a card that asks for a server. The app attaches the choice itself and tells
 * the page nothing (RD-I13), so what was picked is read from the conversation's own list: the first remote server that was not
 * there when the picker was opened.
 *
 * @returns opens the picker; null where there is none (a browser, or an app from before the picker)
 */
export function useRemotePick(sessionId: string, onPicked: (dir: RemoteDir) => void): (() => void) | null {
  const [before, setBefore] = useState<ReadonlySet<string> | null>(null);
  const picked = useRef(onPicked);
  picked.current = onPicked;

  useEffect(() => {
    if (before === null) return undefined;
    let live = true;
    const reread = () => getRemoteDirs(sessionId).then((dirs) => {
      const made = live ? dirs.find((d) => !before.has(d.alias)) : undefined;
      if (made === undefined) return;
      live = false; // two changes close together are two reads: only the first one that sees it answers
      setBefore(null);
      picked.current(made);
    }, () => undefined);
    const changed = (e: Event) => {
      if ((e as CustomEvent<{ sessionId?: string }>).detail?.sessionId === sessionId) void reread();
    };
    window.addEventListener(SESSION_CHANGED, changed);
    return () => {
      live = false;
      window.removeEventListener(SESSION_CHANGED, changed);
    };
  }, [before, sessionId]);

  const picker = remotePicker();
  if (picker === null) return null;
  return () => {
    // The list as it is before the app's window opens. Unread, the window still opens; the person then answers the card by hand.
    getRemoteDirs(sessionId).then((dirs) => setBefore(new Set(dirs.map((d) => d.alias))), () => undefined)
      .finally(() => picker.pick(sessionId));
  };
}
