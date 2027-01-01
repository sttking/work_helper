// web_quvi chat-js/chat/state.js 가운데 작업 공간이 읽는 것 — 지금 대화와 사람의 표시 선호·화면 정책.
import { eventBus } from './event-bus';

export const ChatState = {
  /** 지금 화면의 대화. 새 대화(아직 id 가 없는 것)는 null 이다. */
  currentSessionId: null as string | null,
  /** 답 탭의 SQL 을 접어 여는가 — 사람의 설정(`answerSqlFolded`)이다. */
  answerSqlFolded: false,
  /** 미리보기 표의 헤더를 Semantic Layer 라벨로 보이는가 — 사람의 설정(`dbColumnLabels`)이다. 기본은 컬럼명. */
  dbColumnLabels: false,
  /**
   * 이 사람에게 서는 자리 — 그 사람이 고른 Universe 의 sqlEditor·sqlSteps·resultExport 하한선을 agent 가 푼 값이다. 모르는 동안은 닫혀 있다 —
   * 모르는 값을 모두로 읽으면 SQL 자리가 조용히 열린다.
   */
  policy: { sqlEditor: false, sqlSteps: false, resultExport: false },
};

/** 정책이 정해졌다 — 받는 쪽(편집기·탭 줄)이 자기 표면의 값을 읽는다. */
export function applySurfacePolicy(open: Record<string, boolean> | boolean): void {
  // 하나의 참/거짓은 세 자리 모두에게 — 자리를 따로 고르지 않는 쪽(시험)이 쓴다.
  const of = (key: string) => (typeof open === 'boolean' ? open : open[key] === true);
  ChatState.policy = { sqlEditor: of('sqlEditor'), sqlSteps: of('sqlSteps'), resultExport: of('resultExport') };
  eventBus.emit('ui:surface-policy');
}
