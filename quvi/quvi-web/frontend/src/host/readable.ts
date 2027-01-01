import READER from '@reader/reader.js?raw';
import { pageMarker } from './pageButtons';

/**
 * For the head of a page that the console frames without an origin, ahead of the page's own scripts: one script reads its words for the
 * console (`pageText.ts`), the other names its buttons and marks one (`pageButtons.ts`). They answer the console alone and press nothing.
 */
export function readableScripts(): string {
  // The reader knows whom it answers by the address of its page, which such a page may have none of.
  const from = JSON.stringify({ hash: `#host=${encodeURIComponent(window.location.origin)}` });
  return `<script>(function (location) {${READER}
})(${from});(${pageMarker.toString()})(${JSON.stringify(window.location.origin)})</script>`;
}
