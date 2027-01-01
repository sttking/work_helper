// Purpose: incident — 2026-12-10 UX-1210-37: 데이터 패널 머리 제목이 글 폭대로 줄 나눔에 끼어, 짧은 이름의 탭은 제목·칩·단추가
// 한 줄, 긴 이름의 탭은 단추 묶음이 둘째 줄로 꺾여 탭을 바꿀 때마다 [SQL]·[실행] 이 27~32px 오르내렸다. 제목의 글 폭은 액션 바가
// 줄을 꺾을지 정하는 데 끼지 않아야 한다.
// web_quvi db-view-title-line-break.test.mjs 를 옮긴 것 — 규칙은 workspace.css 에, 제목은 데이터 패널(WorkspacePanel)에 있다.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { cleanup, render } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { WorkspacePanel } from './WorkspacePanel';

const css = readFileSync(join(__dirname, 'workspace.css'), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
const rule = (selector: string) => {
  const m = new RegExp(selector.replace(/[.-]/g, '\\$&') + ' \\{([^}]*)\\}').exec(css);
  expect(m, selector).not.toBeNull();
  return m![1];
};

afterEach(cleanup);

test('머리 제목의 글 폭은 액션 바가 줄을 꺾을지 정하는 데 끼지 않는다', () => {
  const title = rule('.db-view-title');
  // flex-basis 0 이라야 줄 나눔이 제목의 글 폭을 세지 않는다 — 탭마다 이름 길이가 달라도 줄 수가 같다.
  expect(title).toMatch(/flex: 1 1 0;/);
  expect(title).toMatch(/max-width: max-content;/);
  // 줄 나눔이 세는 폭은 min-width 하나다 — 이름과 상관없이 같은 값이다.
  expect(title).toMatch(/min-width: [\d.]+rem;/);
  // 줄에 남는 폭보다 긴 이름은 한 줄에서 말줄임으로 준다.
  expect(title).toMatch(/white-space: nowrap;/);
  expect(title).toMatch(/text-overflow: ellipsis;/);
  render(<WorkspacePanel />);
  expect(document.getElementById('dbViewTitle')!.className, '#dbViewTitle 이 그 규칙을 단다').toBe('db-view-title');
});
