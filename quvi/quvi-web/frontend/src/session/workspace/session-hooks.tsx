// 대화 화면이 작업 공간에 거는 고리 — 모듈을 한 번 배선하고, 대화가 바뀌면 그 대화의 것으로 갈아 세우고, 줄이 바뀔 때마다 답의 SQL
// 을 탭으로 보낸다. 대화 화면(SessionScreen)은 이 고리와 패널·상자를 그리는 자리만 갖는다.
import { useEffect, useRef } from 'react';
import { tn } from '../data/breakdown';
import { holdsUnsent } from '../../desktop/unsent';
import { getSettings } from '../../settings/api';
import { setLeaveGuard } from '../../shell/router';
import type { Row } from '../reducer';
import type { ToolCallEntry } from '../types';
import { ChatResult, turnsOf } from './chat-result';
import { DbSqlPane } from './db-sql-pane';
import { ShapedSql } from './db-shaped-sql';
import { SqlTabs } from './db-sql-tabs';
import { eventBus } from './event-bus';
import { INQUIRY_PURPOSE_REQUIRED, InquiryPurpose } from './inquiry-purpose';
import { loadSurfacePolicy } from './policy';
import { ReleaseRequests, ResultRelease } from './release-request';
import { ResultBoxes } from './result-box';
import { SidebarSavedSql } from './sidebar-saved-sql';
import { ChatState } from './state';
import { useWorkspaceVersion } from './store';
import { UndeclaredInquiries } from './undeclared-inquiries';
import { Workspace } from './workspace';
import { WorkspaceList } from './workspace-list';

let wired = false;

/** 모듈 사이의 배선 — 페이지에 한 번. */
export function initWorkspace(): void {
  if (wired) return;
  wired = true;
  Workspace.init();
  DbSqlPane.init();
  ShapedSql.init();
  SqlTabs.init();
  ChatResult.init();
  ResultBoxes.init();
  SidebarSavedSql.init();
  WorkspaceList.init();
  // 답 탭의 SQL 을 접어 여는가 — 사람의 설정이다. 못 읽으면 편 채로 연다(web_quvi 의 기본값).
  getSettings().then((r) => {
    ChatState.answerSqlFolded = r.applied?.answerSqlFolded === true;
    ChatState.dbColumnLabels = r.applied?.dbColumnLabels === true;
  }, () => undefined);
  holdsUnsent(() => SqlTabs.editedTabs().length > 0);
  // 떠나기 전에 묻는 것 — 새로 고침·창 닫기는 고친 SQL 탭이 있으면 브라우저가 묻는다. 다른 대화로 옮기는 것은 그 대화에서 사라질
  // 탭만 세어 따로 묻는다(아래 고리).
  window.addEventListener('beforeunload', (e) => {
    if (SqlTabs.editedTabs().length === 0) return;
    e.preventDefault();
    e.returnValue = SqlTabs.editedTabs().map((tab) => tn('chat_db.dbSqlTabs.leaveLabel', SqlTabs.titleOf(tab))).join(', ');
  });
}

/**
 * 대화 하나의 작업 공간. 대화가 바뀌면 패널이 닫히고(떠난 대화의 것을 보이던 패널), 답이 세운 탭 중 손대지 않은 것은 버린다. 다른
 * 대화로 가는 길은 그 대화에서 사라질 고친 탭이 있으면 먼저 묻는다.
 *
 * @return 다시 그릴 때마다 바뀌는 수 — 패널의 열림·전체 화면을 화면의 속성으로 싣는다
 */
export function useWorkspaceSession(id: string, entries: Row[], runningWorkflow: string | null): number {
  const version = useWorkspaceVersion();
  useEffect(() => {
    initWorkspace();
    ChatState.currentSessionId = id;
    // 자리는 이 대화가 선 Universe 의 것이다 — 대화마다 읽는다.
    void loadSurfacePolicy(id);
    eventBus.emit('chat:messages-cleared', { reread: false });
    SqlTabs.clear();
    // 조회 목적·해제 요청의 문은 대화 안의 화면 도구로 묻는다 — 대화가 바뀌면 그 대화의 참가자로 다시 묻는다.
    UndeclaredInquiries.reset();
    ResultRelease.reset();
    ReleaseRequests.reset();
    // 목적은 사람의 것이라 대화를 옮겨도 남는다 — 떠난 대화의 보내기를 기다리던 조회마다의 창만 접는다.
    InquiryPurpose.leave();
    void InquiryPurpose.recheck();
    setLeaveGuard({
      needsConfirm: (to) => to !== window.location.pathname && SqlTabs.editedLostOnLeave() > 0,
      confirm: async () => {
        if (!await SqlTabs.confirmLeave()) return false;
        SqlTabs.leave();
        return true;
      },
    });
    return () => setLeaveGuard(null);
  }, [id]);
  useEffect(() => {
    ChatResult.sync(id, entries, runningWorkflow);
  }, [id, entries, runningWorkflow]);
  // 답이 끝나면 방금 한 조회가 선언 대기에 쌓였다. 실패로 끝났으면 그 실패가 목적 없는 조회의 거절일 수 있다 — quring에는 428 이
  // 없어 거절은 턴 안의 도구 실패로 온다. 정책을 다시 읽어 목적이 없으면 창을 연다.
  const running = useRef<string | null>(null);
  const rows = useRef(entries);
  rows.current = entries;
  useEffect(() => {
    const ended = running.current;
    running.current = runningWorkflow;
    if (ended === null || ended === runningWorkflow) return;
    UndeclaredInquiries.afterOutput();
    const refused = purposeRefused(rows.current, ended);
    if (refused || turnFailed(rows.current, ended)) void InquiryPurpose.afterTurnError(refused);
  }, [runningWorkflow]);
  return version;
}

/** 턴이 실패로 끝났다 — 답 없이 끝났거나 그 턴의 도구 호출·서브에이전트가 하나라도 실패했다. */
export function turnFailed(entries: Row[], workflowId: string): boolean {
  if (turnsOf(entries, null).get(workflowId)?.stopped) return true;
  return entries.some((row) => row.workflowId === workflowId
    && (row.entry.type === 'toolCall' || row.entry.type === 'task') && (row.entry as { state?: string }).state === 'fail');
}

/** quvi 가 그 턴의 도구 호출을 목적이 없어 거절했다 — agent 가 그 호출에 `INQUIRY_PURPOSE_REQUIRED` 를 단다. */
export function purposeRefused(entries: Row[], workflowId: string): boolean {
  return entries.some((row) => row.workflowId === workflowId && row.entry.type === 'toolCall'
    && (row.entry as ToolCallEntry).errorCode === INQUIRY_PURPOSE_REQUIRED);
}
