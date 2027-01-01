import ACTIONS from '@kit/report-actions.js?raw';
import ACTIONS_CSS from '@kit/report-actions.css?raw';
import LAYOUT from '@kit/report-layout.js?raw';
import PAGE_FILES from '@kit/page-files.js?raw';
import PAGE_PDF from '@kit/page-pdf.js?raw';
import TOKENS from '@kit/tokens.css?raw';

/**
 * For the head of a draft, ahead of its own scripts: what turns the page into a file when the console asks. quring-web puts the same into a
 * saved app as it serves it (`PageFilesScript`).
 */
export function pageFilesScript(): string {
  // `</` would end the script element.
  const css = JSON.stringify(`${TOKENS}\n${ACTIONS_CSS}`).replace(/</g, '\\u003c');
  return `<script>(function () { var quviPageFiles = { css: ${css}, canvas: true };\n${[PAGE_FILES, PAGE_PDF, LAYOUT, ACTIONS].join('\n')}\n})();</script>`;
}
