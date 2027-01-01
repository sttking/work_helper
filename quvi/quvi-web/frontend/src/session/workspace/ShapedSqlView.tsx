// 권한 적용본 칸 — 문장과 규칙은 quvi-data 가 그 도구의 결과 화면(ui://)으로 낸 것을 그린다. 이 면은 그 화면의 틀과 닫기 단추만 안다.
import { useMemo, useRef } from 'react';
import { ICONS } from '@vendor/chat-js/chat/icons.js';
import { ToolFrame } from '../../host/ToolFrameView';
import type { CallToolResult } from '../../host/session';
import { t } from '../../i18n';
import { useResultPage } from '../../screen/results';
import { ChatState } from './state';
import { screenToolCaller } from './tool-screen';
import { ShapedSql } from './db-shaped-sql';

/** 누른 때 받은 문장 하나. 없으면 그리지 않는다. */
export function ShapedSqlView() {
  const view = ShapedSql.view;
  const sessionId = ChatState.currentSessionId;
  const result = useMemo<CallToolResult | undefined>(() => view === null ? undefined : {
    content: [{ type: 'text', text: JSON.stringify(view.result) }],
    structuredContent: view.result,
    isError: false,
  }, [view]);
  const callTool = useMemo(() => (sessionId ? screenToolCaller(sessionId) : null), [sessionId]);
  const drawn = useRef<HTMLElement>(null);
  useResultPage(t('chat_page.data.shapedSql'), drawn);
  if (!view?.resourceUri || !sessionId || !callTool) return null;
  return (
    <section ref={drawn} className="qb shaped-box" id="dbShapedSql" aria-label={t('chat_page.data.shapedSql')}>
      <ToolFrame sessionId={sessionId} uri={view.resourceUri} title={t('chat_page.data.shapedSql')} result={result}
        callTool={callTool} className="shaped-frame" />
      <button type="button" className="db-view-icon-btn shaped-close" data-tooltip={t('chat_db.shapedSql.close')}
        data-tooltip-pos="bottom" aria-label={t('chat_db.shapedSql.close')} onClick={() => ShapedSql.clear()}>
        <span dangerouslySetInnerHTML={{ __html: ICONS.x }} />
      </button>
    </section>
  );
}
