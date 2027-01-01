// Purpose: invariant — 화면의 쓰기 단추는 쓰지 않는다: 누르면 quvi-data 의 화면 도구를 부를 뿐이고, quvi-data 가 묻는 물음(elicitation)을
// 그 글 그대로 지금 보는 사람에게 보인다. 그 사람이 [승인] 할 때만 승인이 그 물음의 token·state 와 함께 같은 도구·인자로 가고, [거절] 은
// 사유와 함께 거절로, 창을 닫는 것은 답하지 않은 것(cancel)으로 간다 — 그 둘에는 아무것도 쓰이지 않은 것으로 끝난다.
// Rule: MSF-SC6
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('./data-api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./data-api')>()),
  screenCall: vi.fn(),
  screenAnswer: vi.fn(),
}));
vi.mock('../../components/Toast', () => ({ showAlert: vi.fn() }));

import { showAlert } from '../../components/Toast';
import { t } from '../../i18n';
import { screenAnswer, screenCall, type ScreenPending } from './data-api';
import { DbSqlPane } from './db-sql-pane';
import { SqlTabs } from './db-sql-tabs';
import { ScreenAsk } from './screen-ask';
import { SidebarSavedSql } from './sidebar-saved-sql';
import { ChatState } from './state';
import { WorkspacePanel } from './WorkspacePanel';

const PENDING: ScreenPending = {
  id: 'scr-1',
  message: "Delete 'Monthly sales'?",
  requestedSchema: { properties: { choice: { type: 'string', enum: ['approve', 'decline'] },
    text: { type: 'string', title: 'Reason (if you decline)' } }, required: ['choice'] },
  state: 'qd1.state',
  token: 'qsa1.token',
  expiresAt: Date.now() + 60_000,
};
const ITEM = { id: 31, title: 'Monthly sales', sql: 'SELECT 1', mine: true, shared: false, sharedBy: null };

afterEach(cleanup);

beforeEach(() => {
  vi.clearAllMocks();
  ScreenAsk.reset();
  SqlTabs.reset();
  SidebarSavedSql.reset();
  ChatState.currentSessionId = 'abc';
  vi.mocked(screenCall).mockImplementation(async (_s, tool) => (tool === 'saved-sql.delete' ? { pending: PENDING }
    : { result: { items: [], folders: { folders: [], assign: {} }, mayShare: false } }));
});

/** 지우기를 누른다 — 물음이 뜰 때까지. */
async function pressDelete(): Promise<{ removing: Promise<void> }> {
  render(<WorkspacePanel />);
  let removing!: Promise<void>;
  act(() => {
    removing = SidebarSavedSql.remove(ITEM);
  });
  await screen.findByTestId('screen-ask-message');
  // 함수가 약속을 그대로 돌려주면 그 약속이 풀릴 때까지 기다린다 — 감싸서 돌려준다.
  return { removing };
}

test('누름은 묻기만 한다 — 물음은 quvi 의 글 그대로 서고 답하기 전에는 아무 답도 가지 않는다', async () => {
  const { removing } = await pressDelete();

  expect(screen.getByTestId('screen-ask-message').textContent).toBe("Delete 'Monthly sales'?");
  expect(vi.mocked(screenCall)).toHaveBeenCalledWith('abc', 'saved-sql.delete', { id: 31 }, undefined);
  expect(vi.mocked(screenAnswer)).not.toHaveBeenCalled();

  vi.mocked(screenAnswer).mockResolvedValue({ result: { id: 31, deleted: true } });
  const deleted = vi.spyOn(SqlTabs, 'savedDeleted');
  fireEvent.click(screen.getByTestId('screen-ask-approve'));
  await act(() => removing);

  expect(vi.mocked(screenAnswer)).toHaveBeenCalledWith('abc', 'saved-sql.delete', { id: 31 }, PENDING,
    { action: 'accept', content: { choice: 'approve' } }, undefined);
  expect(deleted).toHaveBeenCalledWith(31);
  expect(screen.queryByTestId('screen-ask-message')).toBeNull();
});

test('거절은 사유와 함께 거절로 가고 아무것도 지우지 않는다', async () => {
  const { removing } = await pressDelete();
  vi.mocked(screenAnswer).mockResolvedValue({ result: { decision: 'decline', result: 'Nothing was written — the person declined.' } });
  const deleted = vi.spyOn(SqlTabs, 'savedDeleted');

  fireEvent.change(screen.getByTestId('screen-ask-text'), { target: { value: 'not this one' } });
  fireEvent.click(screen.getByTestId('screen-ask-decline'));
  await act(() => removing);

  expect(vi.mocked(screenAnswer)).toHaveBeenCalledWith('abc', 'saved-sql.delete', { id: 31 }, PENDING,
    { action: 'accept', content: { text: 'not this one', choice: 'decline' } }, undefined);
  expect(deleted).not.toHaveBeenCalled();
});

test('창을 닫으면 답하지 않은 것으로 가고 아무것도 지우지 않는다', async () => {
  const { removing } = await pressDelete();
  vi.mocked(screenAnswer).mockResolvedValue({ result: { message: 'The person did not decide (cancel). Nothing was written.' } });
  const deleted = vi.spyOn(SqlTabs, 'savedDeleted');

  fireEvent.keyDown(screen.getByTestId('screen-ask-message'), { key: 'Escape' });
  await act(() => removing);

  expect(vi.mocked(screenAnswer).mock.calls[0][4]).toEqual({ action: 'cancel' });
  expect(deleted).not.toHaveBeenCalled();
  expect(vi.mocked(showAlert)).not.toHaveBeenCalled();
});

test('지난 물음에 답하면 아무것도 쓰이지 않았다고 그 사람의 언어로 말한다', async () => {
  const { removing } = await pressDelete();
  const { DataError } = await import('./data-api');
  vi.mocked(screenAnswer).mockRejectedValue(new DataError('confirmation.expired', 'the question expired before it was answered'));

  fireEvent.click(screen.getByTestId('screen-ask-approve'));
  await act(() => removing);

  expect(vi.mocked(showAlert).mock.calls[0]).toEqual([t('screenAsk.expired'), 'error']);
});

test('저장 버튼은 이름을 받은 뒤 묻고, 승인한 것만 저장물이 된다', async () => {
  vi.mocked(screenCall).mockImplementation(async (_s, tool) => (tool === 'saved-sql.save' ? { pending: { ...PENDING, message: "Save it as 'm'?" } }
    : { result: { items: [], folders: { folders: [], assign: {} }, mayShare: false } }));
  vi.spyOn(DbSqlPane, 'readSql').mockReturnValue('SELECT 1');
  render(<WorkspacePanel />);
  let saving!: Promise<void>;
  act(() => {
    saving = SidebarSavedSql.save('SELECT 1');
  });
  fireEvent.change(await screen.findByTestId('name-prompt-input'), { target: { value: 'm' } });
  fireEvent.submit(screen.getByTestId('name-prompt-input').closest('form')!);

  expect((await screen.findByTestId('screen-ask-message')).textContent).toBe("Save it as 'm'?");
  expect(vi.mocked(screenCall)).toHaveBeenCalledWith('abc', 'saved-sql.save', { title: 'm', sql: 'SELECT 1' }, undefined);

  vi.mocked(screenAnswer).mockResolvedValue({ result: { id: 44, title: 'm' } });
  const adopted = vi.spyOn(SqlTabs, 'adoptSaved');
  fireEvent.click(screen.getByTestId('screen-ask-approve'));
  await act(() => saving);

  expect(adopted).toHaveBeenCalledWith(44, 'm');
});
