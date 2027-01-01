// Purpose: incident — 2026-12-09 UX-1209-11: 데이터 패널이 표를 기다리는 동안 행 수 칩 자리가 비어 있다가, 표가 오는 순간 칩이 생겨
// 액션 바가 줄을 꺾고 [실행] 이 아래로 밀렸다. 2026-12-10 다시: 그 자리를 12rem 으로 미리 잡자 실제 칩보다 넓어, 기다리는 동안
// [SQL]·[실행] 이 둘째 줄에 섰다가 표가 오면 34px 위로 튀었다. 행 수 칩은 줄 꺾임에 끼지 않고, 기다리는 동안 칩 자리가 서 있다가
// 기다림이 끝나는 어느 길로도 남지 않아야 한다.
// web_quvi db-view-row-chip-slot.test.mjs 를 옮긴 것 — 칩은 데이터 패널(WorkspacePanel)이 DbTableView 의 상태로 그리고, 규칙은
// workspace.css 에 있다.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { act, cleanup, render } from '@testing-library/react';
import { afterAll, beforeAll, expect, test, vi } from 'vitest';

vi.mock('../../i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../i18n')>()),
  t: (key: string, params?: Record<string, string | number>) => [key, ...Object.values(params ?? {})].join(' '),
}));

import { DbTableView } from './db-table-view';
import { WorkspacePanel } from './WorkspacePanel';

const chip = () => document.getElementById('dbViewRowInfo')!;
const pendingChip = () => chip().classList.contains('db-view-stat--pending');

beforeAll(() => {
  // 표 부품은 canvas 로 칸 폭을 잰다 — jsdom 에는 없어 재지 않은 폭으로 선다.
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);
  render(<WorkspacePanel />);
});
afterAll(cleanup);

test('표를 기다리는 동안 행 수 칩 자리가 서 있다', () => {
  act(() => DbTableView.showQueryLoading());

  expect(pendingChip()).toBe(true);
  expect(chip().querySelector('.loading-status'), '칩 안에 진행 표시가 선다').not.toBeNull();
});

test('기다림이 문구나 사유로 끝나면 칩 자리는 걷힌다', () => {
  act(() => DbTableView.showQueryLoading());
  act(() => DbTableView.showQueryError('denied'));
  expect(pendingChip()).toBe(false);
  expect(chip().textContent).toBe('');

  act(() => DbTableView.showQueryLoading());
  act(() => DbTableView.showQueryPlaceholder('not run'));
  expect(pendingChip()).toBe(false);
  expect(chip().textContent).toBe('');
});

test('표가 오면 칩 자리가 행 수·컬럼 수로 바뀐다', () => {
  const a = { name: 'a', dataType: '', numeric: true, groupDigits: false, comment: '' };
  act(() => DbTableView.showQueryLoading());
  act(() => DbTableView.showQueryResult({ columns: [a], rows: [[1], [2], [3]] }, 'SELECT a FROM t'));

  expect(pendingChip()).toBe(false);
  expect(chip().textContent).toContain('rowsShown');
  expect(chip().querySelector('.loading-status')).toBeNull();
});

const css = readFileSync(join(__dirname, 'workspace.css'), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
const rule = (selector: string) => {
  const m = new RegExp(selector.replace(/[.-]/g, '\\$&') + ' \\{([^}]*)\\}').exec(css);
  expect(m, selector).not.toBeNull();
  return m![1];
};

test('행 수 칩의 폭은 액션 바가 줄을 꺾을지 정하는 데 끼지 않는다', () => {
  const rows = rule('.db-view-stat--rows');
  // flex-basis 0 이라야 줄 나눔이 칩의 글 폭을 세지 않는다 — 기다릴 때와 표가 온 뒤 칩 폭이 달라도 줄 수가 같다.
  expect(rows).toMatch(/flex: 1 1 0;/);
  expect(rows).toMatch(/max-width: max-content;/);
  // 줄 나눔이 세는 폭은 min-width 하나다 — 글 폭과 상관없이 같은 값이고, 가장 짧은 칩이 말줄임 없이 서는 폭이다.
  expect(rows).toMatch(/min-width: [\d.]+rem;/);
  expect(chip().classList.contains('db-view-stat--rows'), '#dbViewRowInfo 가 그 규칙을 단다').toBe(true);
});

test('기다리는 동안의 칩 자리는 폭을 미리 잡지 않는다', () => {
  expect(rule('.db-view-stat--pending')).not.toMatch(/min-width/);
});
