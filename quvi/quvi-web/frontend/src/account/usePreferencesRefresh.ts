import { useEffect, useRef } from 'react';
import { currentLang } from '../i18n';
import { setPersonalPrefs } from '../personal/prefs';
import type { Row } from '../session/reducer';
import type { ToolCallEntry } from '../session/types';
import { getSettings } from '../settings/api';
import { setTheme } from '../theme';
import { setTimePrefs } from '../time';

/**
 * Draws the screen again once the agent has changed the viewer's preferences in front of them. Only a call seen running and
 * then done counts, so reading an old conversation changes nothing and a language reload cannot repeat itself.
 */
export function usePreferencesRefresh(entries: Row[]): void {
  const running = useRef(new Set<string>());
  useEffect(() => {
    let changed = false;
    for (const row of entries) {
      const tool = row.entry as ToolCallEntry;
      if (tool.type !== 'toolCall' || !/(^|__)EditSettings$/.test(tool.name) || !tool.input?.includes('my-preferences')) continue;
      if (tool.state === 'run') running.current.add(tool.id);
      else if (running.current.delete(tool.id) && tool.state === 'ok') changed = true;
    }
    if (!changed) return;
    getSettings().then((r) => {
      // The language is baked into the first response, so only a new document speaks it.
      if (r.applied.language !== currentLang()) {
        window.location.reload();
        return;
      }
      setTimePrefs({ timeDisplay: r.applied.timeDisplay, clock: r.applied.clock, timeZone: r.applied.timeZone });
      setTheme(r.applied.theme);
      setPersonalPrefs(r);
    }, () => undefined);
  }, [entries]);
}
