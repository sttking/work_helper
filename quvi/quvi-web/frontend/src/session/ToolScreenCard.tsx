import { useEffect, useRef, useState } from 'react';
import { AttachedFrame } from '../host/AttachedFrame';
import { handToolScreen, readToolScreen, reportToolScreenFailure, resultText, type AttachedScreen } from '../host/toolScreen';
import { Icon } from '../components/Icon';
import { Loading } from '../components/Loading';
import { t } from '../i18n';
import { useResultPage } from '../screen/results';
import { argsText, ToolScreen } from './ToolCard';
import type { ToolCallEntry } from './types';
import { ChatState } from './workspace/state';

type Read = { kind: 'loading' } | { kind: 'none' } | { kind: 'unread' } | { kind: 'read'; screen: AttachedScreen };

/**
 * 결과를 둔 호출 — 그 도구에 지금 붙은 Tool Screen 이 둔 결과로 그린다. 붙은 것이 없거나 다른 사람이 시작한 턴이면 붙기 전의 모습
 * (서버가 밝힌 화면이 있으면 그것)으로 선다.
 */
export function ToolScreenCard({ tool, workflowId, last }: {
  tool: ToolCallEntry;
  workflowId: string;
  /** 이 답에서 같은 도구의 마지막 화면인가 — 앞의 것은 한 줄로 접힌다. */
  last: boolean;
}) {
  const sessionId = ChatState.currentSessionId;
  const [toggled, setToggled] = useState<boolean | null>(null);
  const [read, setRead] = useState<Read>({ kind: 'loading' });
  const [failed, setFailed] = useState(false);
  const open = toggled ?? last;
  const drawn = useRef<HTMLDivElement>(null);
  useResultPage(tool.name, drawn);
  // 접힌 줄은 화면이 붙어 있는지만 본다 — 결과는 펼칠 때 받는다.
  const enough = read.kind === 'none' || (read.kind === 'read' && (!open || read.screen.html !== undefined));

  useEffect(() => {
    if (!sessionId || enough) return undefined;
    let live = true;
    readToolScreen(sessionId, workflowId, tool.id, !open).then(
      (screen) => { if (live) setRead(screen ? { kind: 'read', screen } : { kind: 'none' }); },
      () => { if (live) setRead({ kind: 'unread' }); },
    );
    return () => { live = false; };
  }, [sessionId, workflowId, tool.id, open]); // eslint-disable-line react-hooks/exhaustive-deps -- `enough` follows the read itself

  if (!sessionId || read.kind === 'none') return <ToolScreen tool={tool} />;
  if (read.kind === 'loading') return open ? <Loading /> : null;

  const line = !last && (
    <button type="button" data-looks="keeps" className="tool-screen-line" aria-expanded={open} onClick={() => setToggled(!open)} data-testid="tool-screen-line">
      <Icon name={open ? 'chevronDown' : 'chevronRight'} />
      <span className="tool-call-name">{tool.name}</span>
      <span className="tool-call-arg">{argsText(tool)}</span>
    </button>
  );
  if (!open) return line || null;
  if (read.kind === 'unread') return <>{line}<p className="tool-screen-failed" role="alert">{t('toolScreen.failed')}</p></>;
  const { screen } = read;
  if (screen.html === undefined) return <>{line}<Loading /></>;
  if (failed) {
    return (
      <>
        {line}
        <div className="tool-screen-failed" data-testid="tool-screen-failed">
          <p role="alert">{t('toolScreen.failed')}</p>
          <details>
            <summary>{t('toolScreen.showResult')}</summary>
            <pre className="tool-screen-result">{resultText(screen)}</pre>
          </details>
        </div>
      </>
    );
  }
  return (
    <>
      {line}
      <div ref={drawn} className="tool-call-screen tool-call-screen--attached" data-testid="attached-tool-screen">
        <AttachedFrame screen={screen} title={tool.name} className="tool-call-frame"
          hand={(page) => handToolScreen(sessionId, workflowId, tool.id, page)} onFailed={(page) => {
          setFailed(true);
          if (!page) return;
          // 적지 못해도 화면이 할 일은 끝났다 — 결과는 이미 글로 선다.
          reportToolScreenFailure(sessionId, workflowId, tool.id, screen.version).catch(() => undefined);
        }} />
      </div>
    </>
  );
}
