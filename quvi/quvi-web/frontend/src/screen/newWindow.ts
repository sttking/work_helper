import { askPress } from './press';

// Another window or tab on a screen of the console. The desktop app opens one at once, a browser on the person's press alone. It never says
// whether it let one through (`noopener`, so that the new page takes over nothing this one keeps), so there it is always left to the press.

const inDesktopApp = () => (window as { quringNative?: { platform?: string } }).quringNative?.platform === 'desktop';

/** Null for an address that is not opened twice. */
export function openWindow(address: string): 'ok' | 'press' | null {
  const { origin, pathname, href } = new URL(address, window.location.href);
  if (origin !== window.location.origin || pathname.startsWith('/quvi-bot/')) return null;
  const open = () => window.open(href, '_blank', 'noopener');
  if (inDesktopApp()) {
    open();
    return 'ok';
  }
  askPress('window', open);
  return 'press';
}
