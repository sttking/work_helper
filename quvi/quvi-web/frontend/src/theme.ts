import { useSyncExternalStore } from 'react';
import type { Theme } from './host/session';

/** What a person picks. A palette lies on a light or dark theme; what draws in light or dark alone (an app, the editor) reads that. */
export const THEMES = [
  { id: 'light', scheme: 'light' },
  { id: 'dark', scheme: 'dark' },
  { id: 'solarized-light', scheme: 'light' },
  { id: 'solarized-dark', scheme: 'dark' },
  { id: 'dracula', scheme: 'dark' },
  { id: 'nord', scheme: 'dark' },
] as const satisfies readonly { id: string; scheme: Theme }[];

export type ThemeId = (typeof THEMES)[number]['id'];

const listeners = new Set<() => void>();
let current: ThemeId = initial();

// The server bakes `data-theme` and `data-palette` into the first response (UX-I16); the browser's own colour scheme is not a source, or the
// page would paint one way and then flip.
function initial(): ThemeId {
  const { theme, palette } = document.documentElement.dataset;
  return THEMES.find((t) => t.id === palette)?.id ?? (theme === 'dark' ? 'dark' : 'light');
}

function schemeOf(id: ThemeId): Theme {
  return THEMES.find((t) => t.id === id)?.scheme ?? 'light';
}

function apply(): void {
  const root = document.documentElement.dataset;
  root.theme = schemeOf(current);
  if (current === root.theme) delete root.palette;
  else root.palette = current;
}

/** Light or dark. */
export function getTheme(): Theme {
  return schemeOf(current);
}

export function getThemeId(): ThemeId {
  return current;
}

export function setTheme(next: ThemeId): void {
  if (next === current) return;
  current = next;
  apply();
  listeners.forEach((l) => l());
}

export function subscribeTheme(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

/** Light or dark. */
export function useTheme(): Theme {
  return useSyncExternalStore(subscribeTheme, getTheme);
}

export function useThemeId(): ThemeId {
  return useSyncExternalStore(subscribeTheme, getThemeId);
}

apply();
