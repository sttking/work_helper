import WEBRTC_GUARD from '@vendor/shared-js/report-webrtc-guard.js?raw';
import { DNS_PREFETCH_OFF_META, neutralizeDeclarativeShadow } from '../session/canvas/canvas-iframe';
import { readableScripts } from './readable';
import { frameDocument } from './toolFrame';

/** Screen → host: the page's own script failed. quring's method — the standard has none. */
export const SCREEN_ERROR = 'quvi/notifications/error';

// What a Tool Screen may paint with: the console's own tokens by the same names, so a page follows the theme without knowing it.
export const SCREEN_TOKENS = [
  '--fill-ground', '--fill-surface', '--fill-surface-alt', '--fill-hover', '--fill-selected', '--fill-brand', '--fill-brand-weak',
  '--fill-danger', '--fill-danger-weak', '--fill-success', '--fill-success-weak', '--fill-warning', '--fill-warning-weak', '--fill-strong',
  '--fill-category-blue', '--fill-category-green', '--fill-category-red', '--fill-category-amber', '--fill-category-purple', '--fill-category-indigo',
  '--text-primary', '--text-secondary', '--text-tertiary', '--text-brand', '--text-on-brand', '--text-danger', '--text-success', '--text-warning',
  '--text-category-blue', '--text-category-green', '--text-category-red', '--text-category-amber', '--text-category-purple', '--text-category-indigo',
  '--border-line', '--border-strong', '--border-brand', '--border-brand-weak', '--border-danger', '--border-warning',
  '--radius-control', '--radius-card', '--radius-pill', '--radius-chip',
  '--font-body', '--font-mono', '--type-title', '--type-heading', '--type-body', '--type-label', '--type-caption', '--type-micro',
] as const;

const SPACES: Record<string, string> = {
  '--space-1': '4px', '--space-2': '8px', '--space-3': '12px', '--space-4': '16px', '--space-5': '24px', '--space-6': '32px',
};

export type ScreenStyle = Record<string, string>;

/** The tokens' values in the console right now. */
export function screenStyle(): ScreenStyle {
  const computed = getComputedStyle(document.documentElement);
  const out: ScreenStyle = { ...SPACES };
  for (const name of SCREEN_TOKENS) {
    const value = computed.getPropertyValue(name).trim();
    if (value !== '') out[name] = value;
  }
  return out;
}

// Runs inside the page, ahead of its own script. It says when that script fails, keeps the tokens on the root, and turns a press on a
// link into the standard's request — the page itself can open nothing.
function bootstrap(initial: { theme: string; lang: string; style: ScreenStyle }, errorMethod: string): void {
  const send = (message: object) => window.parent.postMessage({ jsonrpc: '2.0', ...message }, '*');
  const root = document.documentElement;
  const apply = (context: { theme?: string; lang?: string; style?: ScreenStyle }) => {
    if (context.theme) {
      root.setAttribute('data-theme', context.theme);
      root.style.colorScheme = context.theme;
    }
    if (context.lang) root.lang = context.lang;
    for (const [name, value] of Object.entries(context.style ?? {})) root.style.setProperty(name, value);
  };
  apply(initial);
  const failed = () => send({ method: errorMethod });
  window.addEventListener('error', (e) => {
    // The browser reports a delayed observer this way; nothing failed.
    if (!String(e.message).startsWith('ResizeObserver loop')) failed();
  });
  window.addEventListener('unhandledrejection', failed);
  window.addEventListener('message', (e) => {
    if (e.source === window.parent && e.data?.method === 'ui/notifications/host-context-changed') apply(e.data.params ?? {});
  });
  let links = 0;
  document.addEventListener('click', (e) => {
    const link = (e.target as Element | null)?.closest?.('a[href]');
    const href = link?.getAttribute('href') ?? '';
    if (!link || href.startsWith('#')) return;
    e.preventDefault();
    links += 1;
    send({ id: `quvi-link-${links}`, method: 'ui/open-link', params: { url: href } });
  });
}

/**
 * The document of a tool's screen: the policy, then the guards for what a policy does not cover (WebRTC, DNS prefetch), then `own`, then
 * the scripts that read its words for the console and mark a button there. Then the page.
 */
export function screenDocument(html: string, own = ''): string {
  return frameDocument(`<script>${WEBRTC_GUARD}</script>${DNS_PREFETCH_OFF_META}${own}${readableScripts()}${neutralizeDeclarativeShadow(html)}`);
}

/** The document of an attached Tool Screen, which also follows the console's look and tells when its script fails. */
export function attachedDocument(html: string, theme: string, lang: string, style: ScreenStyle): string {
  // `<` cannot close the script element from inside a string.
  const initial = JSON.stringify({ theme, lang, style }).replace(/</g, '\\u003c');
  return screenDocument(html, `<script>(${bootstrap.toString()})(${initial},${JSON.stringify(SCREEN_ERROR)})</script>`);
}
