import { injectAtHeadStart } from '@vendor/shared-js/canvas-bridge.js';
import CHART_JS from '@vendor/shared-js/vendor/chart.umd.min.js?raw';
import KIT from '@kit/report-kit.js?raw';
import WORDS from '@kit/report-kit-words.js?raw';

// 라이브러리가 통째로 글로 실린다 — 첫 화면의 번들에 들지 않게 Canvas 를 그릴 때 import() 로 부른다.

/** Chart.js 와 차트 키트를 페이지의 script 보다 앞에 심는다. 키트의 문구는 iframe 주소의 `lang` 을 읽는다. */
export function withChartKit(html: string): string {
  return injectAtHeadStart(html, [CHART_JS, WORDS, KIT].map((script) => `<script>${script}</script>`).join(''));
}
