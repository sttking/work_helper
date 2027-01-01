// Purpose: invariant — 이름 창의 저장이 묻는 물음에 사람이 [거절] 하거나 그 물음을 닫으면 이름 창은 친 이름을 든 채 남아 저장하지
// 않았다고 말하고, 그대로 다시 눌러 승인하면 저장되고 닫힌다. Saved SQL 저장·이름 바꾸기와 폴더 만들기·이름 바꾸기가 모두 그렇다.
// Rule: UX-I25
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('./data-api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./data-api')>()),
  screenCall: vi.fn(),
  screenAnswer: vi.fn(),
}));
vi.mock('../../components/Toast', () => ({ showAlert: vi.fn() }));

import { t } from '../../i18n';
import { screenAnswer, screenCall, type ScreenPending } from './data-api';
import { SqlTabs } from './db-sql-tabs';
import { NamePrompt } from './name-prompt';
import { SavedSqlFolders } from './saved-sql-folders';
import { ScreenAsk } from './screen-ask';
import { SidebarSavedSql } from './sidebar-saved-sql';
import { ChatState } from './state';
import { WorkspacePanel } from './WorkspacePanel';

const PENDING: ScreenPending = {
  id: 'scr-1',
  message: 'Save it?',
  requestedSchema: { properties: { choice: { type: 'string', enum: ['approve', 'decline'] } }, required: ['choice'] },
  state: 'qd1.state',
  token: 'qsa1.token',
  expiresAt: Date.now() + 60_000,
};
const ITEM = { id: 31, title: 'Monthly sales', sql: 'SELECT 1', mine: true, shared: false, sharedBy: null };
const FOLDERS = { folders: [], assign: {} };

afterEach(cleanup);

beforeEach(() => {
  vi.clearAllMocks();
  ScreenAsk.reset();
  NamePrompt.reset();
  SqlTabs.reset();
  SidebarSavedSql.reset();
  SavedSqlFolders.reset();
  ChatState.currentSessionId = 'abc';
  vi.mocked(screenCall).mockImplementation(async (_s, _tool, args) => (args ? { pending: PENDING }
    : { result: { items: [], folders: FOLDERS, mayShare: false } }));
});

const input = () => screen.getByTestId('name-prompt-input') as HTMLInputElement;
const submit = () => fireEvent.submit(input().closest('form')!);

const SAVES: [string, () => Promise<void>, unknown][] = [
  ['Saved SQL 저장', () => SidebarSavedSql.save('SELECT 1'), { id: 44, title: 'typed name' }],
  ['Saved SQL 이름 바꾸기', () => SidebarSavedSql.rename(ITEM), { id: 31, title: 'typed name' }],
  ['폴더 만들기', () => SavedSqlFolders.create(), FOLDERS],
  ['폴더 이름 바꾸기', () => SavedSqlFolders.rename({ id: 'f1', name: 'Old' }), FOLDERS],
];
const REFUSALS: [string, () => void][] = [
  ['거절하면', () => fireEvent.click(screen.getByTestId('screen-ask-decline'))],
  ['닫으면', () => fireEvent.keyDown(screen.getByTestId('screen-ask-message'), { key: 'Escape' })],
];

for (const [name, open, saved] of SAVES) {
  for (const [how, refuse] of REFUSALS) {
    test(`${name}: 물음을 ${how} 친 이름이 남고, 다시 눌러 승인하면 저장되고 닫힌다`, async () => {
      render(<WorkspacePanel />);
      let saving!: Promise<void>;
      act(() => {
        saving = open();
      });
      fireEvent.change(await screen.findByTestId('name-prompt-input'), { target: { value: 'typed name' } });
      submit();
      await screen.findByTestId('screen-ask-message');
      vi.mocked(screenAnswer).mockResolvedValue({ result: { decision: 'decline' } });
      refuse();

      expect(await screen.findByText(t('screenAsk.notSaved'))).toBeTruthy();
      expect(input().value).toBe('typed name');
      expect(input().disabled).toBe(false);

      submit();
      await screen.findByTestId('screen-ask-message');
      vi.mocked(screenAnswer).mockResolvedValue({ result: saved });
      fireEvent.click(screen.getByTestId('screen-ask-approve'));
      await act(() => saving);
      await waitFor(() => expect(screen.queryByTestId('name-prompt-input')).toBeNull());
    });
  }
}
