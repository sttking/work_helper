// 답을 그리는 라이브러리 — web_quvi 채팅과 같은 판을 `src/vendor/` 에 그 배치대로 복사해 두었다(air-gap, CDN 없음).
// 벤더 파일은 UMD·전역 스크립트라 ES 모듈로 가져오면 전역이 서지 않는다(sql-formatter 는 `this` 를 쓰고 hljs 는 `var` 다) —
// 해시 붙은 파일로 내보내 <script> 로 싣는다.
import markedUrl from '@vendor/shared-js/vendor/marked.min.js?url';
import sqlFormatterUrl from '@vendor/shared-js/vendor/sql-formatter.min.js?url';
import highlightUrl from '@vendor/chat-js/vendor/highlight.min.js?url';
import hljsSqlUrl from '@vendor/chat-js/vendor/hljs-sql.min.js?url';
import chartUrl from '@vendor/shared-js/vendor/chart.umd.min.js?url';
import mermaidUrl from '@vendor/js/libs/mermaid/mermaid.min.js?url';
import { loadScript } from '../../libs';

/** 답 글을 그리는 라이브러리 — 다 서기 전에 그린 답은 글자로 보이고, 선 뒤에 다시 그린다. hljs-sql 은 hljs 위에 선다. */
export function loadMarkdown(): Promise<void> {
  return Promise.all([loadScript(markedUrl), loadScript(sqlFormatterUrl), loadScript(highlightUrl)])
    .then(() => loadScript(hljsSqlUrl))
    .then(() => {
      // trap: markdown-renderer 는 hljs 가 모르는 언어의 블록에서 `language-*` class 를 떨군다 — 차트·mermaid 블록을 찾을 수
      // 있게 별칭으로 둔다(차트 원문은 JSON 이라 강조도 맞다).
      const hljs = (window as unknown as { hljs?: { registerAliases(a: string[], o: { languageName: string }): void } }).hljs;
      hljs?.registerAliases(['chart'], { languageName: 'json' });
      hljs?.registerAliases(['mermaid'], { languageName: 'plaintext' });
    });
}

/** 차트는 처음 차트 블록이 나올 때 한 번 싣는다. */
export function loadChart(): Promise<ChartConstructor> {
  return loadScript(chartUrl).then(() => {
    const ctor = (window as unknown as { Chart?: ChartConstructor }).Chart;
    if (ctor === undefined) throw new Error('Chart.js did not load');
    return ctor;
  });
}

/** mermaid(5MB 남짓)는 처음 다이어그램 블록이 나올 때 한 번 싣는다. */
export function loadMermaid(): Promise<Mermaid> {
  return loadScript(mermaidUrl).then(() => {
    const m = (window as unknown as { mermaid?: Mermaid }).mermaid;
    if (m === undefined) throw new Error('mermaid did not load');
    return m;
  });
}

export interface Mermaid {
  initialize(config: object): void;
  render(id: string, text: string): Promise<{ svg: string }>;
}

export interface ChartInstance {
  destroy(): void;
}

export interface ChartConstructor {
  new (canvas: HTMLCanvasElement, config: unknown): ChartInstance;
  defaults: { color: string; font: { family: string }; scale: { grid: { color: string }; border: { color: string } } };
}
