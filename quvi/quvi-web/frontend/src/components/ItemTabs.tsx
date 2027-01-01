import { useCallback, useEffect, useRef, useState } from 'react';
import type { KeyboardEvent } from 'react';
import { t } from '../i18n';
import { cx } from './cx';

export interface ItemTab {
  id: string;
  name: string;
  /** Turned off where it lives — drawn dim, like the list's off rows. */
  off?: boolean;
  /** Holds values not applied or saved: a dot stands in the close button's place until hovered. */
  dirty?: boolean;
}

interface Props {
  tabs: ItemTab[];
  active: string | null;
  onOpen: (id: string) => void;
  /** Close asks nothing — a screen that holds unsaved values confirms before it drops the tab. */
  onClose: (id: string) => void;
  /** The panel's id, for `aria-controls`. */
  panelId?: string;
  'aria-label'?: string;
  className?: string;
}

/**
 * The strip above a framed list's panel: one tab per opened item. Arrows, Home and End move focus; Delete and a middle click close.
 * The scrollbar is hidden (it would cut the tab from the panel) — a vertical wheel scrolls the strip sideways instead.
 */
export function ItemTabs({ tabs, active, onOpen, onClose, panelId, className, ...rest }: Props) {
  const strip = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const el = strip.current;
    if (!el) return;
    const onWheel = (ev: WheelEvent) => {
      if (el.scrollWidth <= el.clientWidth || Math.abs(ev.deltaX) > Math.abs(ev.deltaY)) return;
      ev.preventDefault();
      el.scrollLeft += ev.deltaY;
    };
    // Not React's onWheel: that listener is passive and cannot stop the page from scrolling.
    el.addEventListener('wheel', onWheel, { passive: false });
    return () => el.removeEventListener('wheel', onWheel);
  }, []);

  useEffect(() => {
    strip.current?.querySelector('.item-tab--active')?.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
  }, [active]);

  const onKeyDown = (ev: KeyboardEvent<HTMLDivElement>) => {
    const names = Array.from(strip.current?.querySelectorAll<HTMLButtonElement>('.item-tab__name') ?? []);
    const at = names.indexOf(document.activeElement as HTMLButtonElement);
    if (at < 0) return;
    if (ev.key === 'Delete') {
      ev.preventDefault();
      onClose(tabs[at].id);
      return;
    }
    const to = ev.key === 'ArrowRight' ? (at + 1) % names.length : ev.key === 'ArrowLeft' ? (at - 1 + names.length) % names.length
      : ev.key === 'Home' ? 0 : ev.key === 'End' ? names.length - 1 : -1;
    if (to < 0) return;
    ev.preventDefault();
    names[to].focus();
  };

  return (
    <div ref={strip} className={cx('item-tabs', className)} role="tablist" translate="no" aria-label={rest['aria-label']} onKeyDown={onKeyDown}>
      {tabs.map((tab) => {
        const on = tab.id === active;
        const close = t('part.itemTabs.close', { name: tab.name });
        return (
          <div key={tab.id} className={cx('item-tab', on && 'item-tab--active', tab.dirty && 'item-tab--dirty')} data-ntab={tab.id}
            onAuxClick={(ev) => { if (ev.button === 1) { ev.preventDefault(); onClose(tab.id); } }}>
            <button type="button" className="item-tab__name" role="tab" aria-selected={on} aria-controls={panelId} tabIndex={on ? 0 : -1}
              title={tab.name} data-off={tab.off ? '' : undefined} onClick={() => onOpen(tab.id)}>{tab.name}</button>
            <button type="button" className="item-tab__close" aria-label={close} data-tooltip={close} onClick={() => onClose(tab.id)}>
              <span className="item-tab__dot" aria-hidden="true" />
              <svg viewBox="0 0 24 24" width="12" height="12" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" aria-hidden="true">
                <line x1="6" y1="6" x2="18" y2="18" /><line x1="18" y1="6" x2="6" y2="18" />
              </svg>
            </button>
          </div>
        );
      })}
    </div>
  );
}

function readIds(key: string): string[] {
  try {
    const raw: unknown = JSON.parse(localStorage.getItem(key) ?? '[]');
    return Array.isArray(raw) ? raw.map(String) : [];
  } catch {
    return [];
  }
}

function storeIds(key: string, ids: string[]) {
  try {
    localStorage.setItem(key, JSON.stringify(ids));
  } catch {
    // Not stored: the tabs still stand on this screen.
  }
}

interface TabsState {
  ids: string[];
  active: string | null;
}

/**
 * Which items are open and which one is shown. The open ones are kept in this browser under `storageKey` — one key per screen
 * (and per Universe where it matters), or two screens mix their tabs; the address carries only the shown one (`fromAddress`).
 * On first use it keeps the stored ids that still `exist`, adds `fromAddress`, and opens `fallback` when nothing is left.
 */
export function useItemTabs({ storageKey, exists, fromAddress = null, fallback = null }: {
  storageKey: string;
  exists: (id: string) => boolean;
  fromAddress?: string | null;
  fallback?: string | null;
}) {
  const [state, setState] = useState<TabsState>(() => {
    const ids = readIds(storageKey).filter((id, i, all) => exists(id) && all.indexOf(id) === i);
    if (fromAddress && exists(fromAddress) && !ids.includes(fromAddress)) ids.push(fromAddress);
    if (!ids.length && fallback && exists(fallback)) ids.push(fallback);
    storeIds(storageKey, ids);
    return { ids, active: fromAddress && exists(fromAddress) ? fromAddress : (ids[0] ?? null) };
  });

  const update = useCallback((next: (s: TabsState) => TabsState) => setState((s) => {
    const n = next(s);
    if (n.ids !== s.ids) storeIds(storageKey, n.ids);
    return n;
  }), [storageKey]);

  /** Opens `id` as a tab, or goes to it when it is already open. */
  const open = useCallback((id: string) => {
    if (!exists(id)) return;
    update((s) => ({ ids: s.ids.includes(id) ? s.ids : [...s.ids, id], active: id }));
  }, [exists, update]);

  /** Closing the shown tab shows the one that took its place. */
  const close = useCallback((id: string) => update((s) => {
    const at = s.ids.indexOf(id);
    if (at < 0) return s;
    const ids = s.ids.filter((x) => x !== id);
    return { ids, active: id === s.active ? (ids[Math.min(at, ids.length - 1)] ?? null) : s.active };
  }), [update]);

  /** Drops tabs of items that are gone (a deleted row); opens `fallback` when no tab is left. */
  const prune = useCallback((pruneFallback: string | null = fallback) => update((s) => {
    let ids = s.ids.filter((id) => exists(id));
    let active = s.active && ids.includes(s.active) ? s.active : (ids[0] ?? null);
    if (!active && pruneFallback && exists(pruneFallback)) {
      ids = [pruneFallback];
      active = pruneFallback;
    }
    return ids.length === s.ids.length && active === s.active ? s : { ids, active };
  }), [exists, fallback, update]);

  return { ids: state.ids, active: state.active, open, close, prune };
}
