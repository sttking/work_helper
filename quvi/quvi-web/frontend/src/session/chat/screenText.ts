import { useEffect, useState } from 'react';
import { authFetch } from '../../auth/token';
import { currentLang, type Lang } from '../../i18n';

/** The three spots of the chat screen that take a Universe's own words (CW-I22); every other wording is the product's. */
export type ScreenSpot = 'emptyHeading' | 'inputHint' | 'footnote';

/** Spot → screen language → words, as `/api/screen-text` answers; a spot or language the Universe did not set is absent. */
export type ScreenTexts = Partial<Record<ScreenSpot, Partial<Record<Lang, string>>>>;

/**
 * What the screen shows at the three spots. Until `ready` the spots show nothing, so the product wording never flashes
 * before the Universe's; once ready a spot without `words` shows the product wording.
 */
export interface ScreenWords {
  ready: boolean;
  emptyHeading?: string;
  inputHint?: string;
  footnote?: string;
}

const cache = new Map<string, ScreenTexts>();

/** The footnote a conversation showed last — its room is kept where the footnote is not read yet, and in the talk of people. */
export const footnoteBefore: { text?: string } = {};

/** The words just changed (or the person's Universes did) — the next screen reads them again. */
export function forgetScreenTexts(): void {
  cache.clear();
  footnoteBefore.text = undefined;
}

async function load(universeId: number | undefined): Promise<ScreenTexts> {
  const res = await authFetch(universeId === undefined ? '/api/screen-text' : `/api/screen-text?universeId=${universeId}`);
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  const body = (await res.json()) as { texts?: ScreenTexts };
  return body.texts ?? {};
}

export function wordsOf(texts: ScreenTexts, lang: Lang): ScreenWords {
  const pick = (spot: ScreenSpot) => texts[spot]?.[lang]?.trim() || undefined;
  return { ready: true, emptyHeading: pick('emptyHeading'), inputHint: pick('inputHint'), footnote: pick('footnote') };
}

/**
 * The words of a Universe at the three spots (`universeId` absent: the person's default one). `known` false means the screen
 * does not yet know which Universe it stands in, so nothing is read and nothing is shown. What cannot be read leaves the
 * product wording — the screen never stays blank.
 */
export function useScreenWords(universeId: number | undefined, known = true): ScreenWords {
  const key = String(universeId ?? 'default');
  const [loaded, setLoaded] = useState<{ key: string; texts: ScreenTexts } | null>(null);
  useEffect(() => {
    if (!known || cache.has(key)) return;
    let live = true;
    load(universeId).then(
      (texts) => { cache.set(key, texts); if (live) setLoaded({ key, texts }); },
      (e: unknown) => { console.warn('Failed to load the chat screen words, keeping the product ones', e); if (live) setLoaded({ key, texts: {} }); },
    );
    return () => { live = false; };
  }, [key, known, universeId]);
  if (!known) return { ready: false };
  const texts = cache.get(key) ?? (loaded?.key === key ? loaded.texts : undefined);
  return texts === undefined ? { ready: false } : wordsOf(texts, currentLang());
}
