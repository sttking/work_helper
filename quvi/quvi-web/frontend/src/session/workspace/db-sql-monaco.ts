// web_quvi chat-js/chat/db-sql-monaco.js 가운데 테마와 미리 받기만 옮긴 것 — 싣는 것은 `src/libs.ts` 의 loadMonaco 하나다.

import { MONACO_VS } from '../../libs';

const USED_KEY = 'quvi.sqlEditor.used';

/**
 * 채팅 화면의 Monaco 편집기(SQL 편집기·보고서 소스 보기)가 함께 쓰는 테마.
 *
 * ⚠️ Monaco 의 테마는 전역이다 — 편집기를 만들며 다른 theme 를 주면 이미 떠 있는 편집기까지 그 색으로
 * 바뀐다. 편집기마다 테마를 따로 두지 말고 이것 하나를 쓴다.
 */
export const THEME = 'quvi-sql-dark';

/** highlight.js github-dark 와 같은 색 — 답변·북마크에 뜨는 SQL 과 편집기의 SQL 이 같은 글자로 보여야 한다. */
export function defineTheme(monaco: { editor: { defineTheme(name: string, data: object): void } }): void {
  monaco.editor.defineTheme(THEME, {
    base: 'vs-dark',
    inherit: true,
    rules: [
      { token: 'keyword', foreground: 'ff7b72' },
      { token: 'operator', foreground: 'ff7b72' },
      { token: 'predefined', foreground: 'd2a8ff' },
      { token: 'string', foreground: 'a5d6ff' },
      { token: 'number', foreground: '79c0ff' },
      { token: 'comment', foreground: '8b949e' },
      { token: 'identifier', foreground: 'c9d1d9' },
      { token: 'delimiter', foreground: 'c9d1d9' },
      // vs-dark 가 SQL 전용으로 둔 규칙(문자열 빨강·연산자 회색)이 위의 일반 규칙보다 구체적이라 이긴다 — 덮는다.
      { token: 'string.sql', foreground: 'a5d6ff' },
      { token: 'operator.sql', foreground: 'ff7b72' },
      // 보고서 소스(HTML·CSS·JS) — SQL 토큰에는 없는 이름이라 SQL 색은 그대로다.
      { token: 'tag', foreground: '7ee787' },
      { token: 'metatag', foreground: 'ff7b72' },
      { token: 'attribute.name', foreground: '79c0ff' },
      { token: 'attribute.value', foreground: 'a5d6ff' },
      { token: 'type', foreground: 'ffa657' },
      { token: 'regexp', foreground: 'a5d6ff' },
    ],
    colors: {
      'editor.background': '#0d1117',
      'editor.foreground': '#c9d1d9',
      'editorCursor.foreground': '#c9d1d9',
      'editor.lineHighlightBackground': '#161b22',
      'editor.selectionBackground': '#264f78',
      'editorLineNumber.foreground': '#6e7681',
      'editorLineNumber.activeForeground': '#c9d1d9',
      'editorWidget.background': '#161b22',
      'editorSuggestWidget.background': '#161b22',
      'editorSuggestWidget.border': '#30363d',
      'editorSuggestWidget.selectedBackground': '#1f6feb66',
      'editorHoverWidget.background': '#161b22',
      'editorHoverWidget.border': '#30363d',
    },
  });
}

/**
 * 편집기를 써 본 브라우저라면 한가할 때 파일을 받아 둔다. 실행은 하지 않는다(파싱 비용도 미룬다). 한 번이라도 연 사람은
 * 다음 방문에서 편집기를 열 공산이 크고, 브라우저가 한가할 때 캐시를 데워 두면 여는 순간 디스크에서 뜬다.
 *
 * ⛔ `editor.main.css` 는 목록에 넣지 말 것. Monaco 의 CSS 로더는 같은 href 의 `<link>` 가 문서에 있으면
 * rel 을 보지 않고 이미 실린 것으로 치고 건너뛴다 — prefetch 링크가 먼저 붙으면 편집기가 스타일 없이
 * 떠서 글자는 안 보이고 숨은 입력칸이 흰 줄로, 후보 목록이 맨 글자로 드러난다.
 */
export function prefetchMonaco(): void {
  let used = false;
  try {
    used = localStorage.getItem(USED_KEY) === '1';
  } catch {
    // 저장소가 막힌 브라우저 — 미리 받기를 건너뛸 뿐이다.
  }
  if (!used || (window as unknown as { monaco?: unknown }).monaco) return;
  const idle: (cb: () => void, opts?: { timeout: number }) => void = window.requestIdleCallback
    ? (cb, opts) => window.requestIdleCallback(cb, opts)
    : (cb) => setTimeout(cb, 3000);
  idle(() => {
    // 한국어 메시지(nls.messages.ko.js)는 넣지 않는다 — loadMonaco 가 싣지 않는 파일이다.
    const files = ['loader.js', 'editor/editor.main.js', 'basic-languages/sql/sql.js'];
    files.forEach((file) => {
      const link = document.createElement('link');
      link.rel = 'prefetch';
      link.href = `${MONACO_VS}/${file}`;
      document.head.appendChild(link);
    });
  }, { timeout: 10000 });
}

export function markMonacoUsed(): void {
  try {
    localStorage.setItem(USED_KEY, '1');
  } catch {
    // 위와 같다.
  }
}
