// Purpose: invariant — 도착한 답은 화면을 옮기지 않는다. 데이터 패널에 서 있던 과정 탭이 그 답의 항목 탭으로 바뀔 때만 그 자리에
// 서고(항목이 모두 실패했으면 마지막 항목에), 사람이 Canvas 탭으로 옮겨 가 있거나 Canvas 가 만들어지는 중이면 패널은 열린 그대로 둔다.
// Rule: CW-I3
// web_quvi sql-tab-arrival-keeps-panel.test.mjs 를 옮긴 것 — 서 있는 탭(Canvas·SQL)과 canvasBusy 는 그대로라 같은 판정을 본다.
import { beforeEach, expect, test, vi } from 'vitest';
import { SqlTabs, type ItemSpec } from './db-sql-tabs';
import { DbSqlPane } from './db-sql-pane';
import { SURFACE_CANVAS, SURFACE_SQL, Workspace, type Surface } from './workspace';

const answerItem = (workflowId: string): ItemSpec => ({ workflowId, index: 0, stored: false, question: 'q', sql: 'SELECT 1', primary: true });
const failedItem = (index: number): ItemSpec =>
  ({ workflowId: 'wf', index, stored: false, question: 'q', sql: `SELECT ${index}`, error: 'boom', primary: false });

/** 과정 탭 하나가 탭 줄의 활성 탭이고, 패널은 열려 있으며 주어진 탭이 서 있다. */
function stepShownOn(surface: Surface) {
  const step = SqlTabs.openStep({ sql: 'SELECT 0', workflowId: 'wf', question: 'q' })!;
  SqlTabs.activeId = step.id;
  SqlTabs.currentSet = step.set;
  Workspace.activeSurface = surface;
  Workspace.opened = true;
}

function arrive() {
  SqlTabs.openItems({ workflowId: 'wf', items: [answerItem('wf')] });
  return SqlTabs.tabs.find((t) => t.kind === 'answer')!;
}

beforeEach(() => {
  SqlTabs.reset();
  Workspace.reset();
  // 편집기는 활성 탭이 든 문장을 그대로 보인다 — 안 그러면 서 있던 과정 탭이 고친 탭으로 읽혀 걷히지 않는다.
  vi.spyOn(DbSqlPane, 'readSql').mockImplementation(() => SqlTabs.active()?.sql ?? '');
});

test('보던 과정 탭이 항목 탭으로 바뀌면 데이터 패널에서 그 자리에 선다', () => {
  stepShownOn(SURFACE_SQL);

  const tab = arrive();

  expect(SqlTabs.activeId).toBe(tab.id);
  expect(Workspace.isOpen()).toBe(true);
  expect(Workspace.activeSurface).toBe(SURFACE_SQL);
});

test('사람이 Canvas 탭으로 옮겨 간 뒤 답이 오면 패널은 Canvas 탭을 연 그대로다', () => {
  stepShownOn(SURFACE_CANVAS);

  arrive();

  expect(Workspace.isOpen(), '도착이 Canvas 탭을 보던 패널을 닫지 않는다').toBe(true);
  expect(Workspace.activeSurface).toBe(SURFACE_CANVAS);
});

test('Canvas 가 만들어지는 중이면 옮겨 가지 않고 데이터 패널도 열린 그대로 둔다', () => {
  stepShownOn(SURFACE_SQL);
  Workspace.canvasBusy = true;

  const tab = arrive();

  expect(SqlTabs.activeId).not.toBe(tab.id);
  expect(Workspace.isOpen()).toBe(true);
  expect(Workspace.activeSurface).toBe(SURFACE_SQL);
});

test('항목이 모두 실패한 답이 오면 데이터 패널은 닫히지 않고 마지막 항목에 선다', () => {
  stepShownOn(SURFACE_SQL);

  SqlTabs.openItems({ workflowId: 'wf', items: [failedItem(0), failedItem(1)] });

  const last = SqlTabs.tabs.find((t) => t.kind === 'answer' && t.index === 1)!;
  expect(SqlTabs.activeId).toBe(last.id);
  expect(Workspace.isOpen(), '실패한 결과가 온 자리에서 패널을 닫지 않는다').toBe(true);
  expect(Workspace.activeSurface).toBe(SURFACE_SQL);
});

test('항목이 모두 실패한 답도 Canvas 가 만들어지는 중이면 옮겨 가지 않고 패널은 열린 그대로다', () => {
  stepShownOn(SURFACE_SQL);
  Workspace.canvasBusy = true;

  SqlTabs.openItems({ workflowId: 'wf', items: [failedItem(0)] });

  expect(SqlTabs.activeId).toBeNull();
  expect(Workspace.isOpen()).toBe(true);
  expect(Workspace.activeSurface).toBe(SURFACE_SQL);
});

test('보던 과정 탭을 걷은 답이 자리를 하나도 남기지 않으면 데이터 패널을 닫는다', () => {
  stepShownOn(SURFACE_SQL);

  SqlTabs.openItems({ workflowId: 'wf', items: [] });

  expect(Workspace.isOpen()).toBe(false);
});
