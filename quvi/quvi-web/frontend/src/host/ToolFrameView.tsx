import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { t } from '../i18n';
import { useTheme } from '../theme';
import { Loading } from '../components/Loading';
import { screenDocument } from './attachedScreen';
import { FRAME_SANDBOX, ToolFrameHost } from './toolFrame';
import type { CallToolResult, HostContext } from './session';
import { handUiResource, readUiResource } from './uiResource';

type Phase = { kind: 'loading' } | { kind: 'failed' } | { kind: 'ready'; address: string };

export function readContext(theme: HostContext['theme'], width: number): HostContext {
  return {
    theme,
    lang: document.documentElement.lang || navigator.language || 'en',
    tz: Intl.DateTimeFormat().resolvedOptions().timeZone,
    density: 'comfortable',
    width,
  };
}

/**
 * Draws the screen a tool names (`ui://…`, MCP Apps) beside the result it draws. The page lives in an iframe with no origin and
 * no network; it hears the result and the host's context, and it calls tools only through `callTool`.
 */
export function ToolFrame({ sessionId, uri, title, result, toolInput, callTool, className }: {
  sessionId: string;
  uri: string;
  title: string;
  /** What the screen draws; may arrive after the page is up. */
  result?: CallToolResult;
  toolInput?: Record<string, unknown>;
  callTool: (name: string, args: Record<string, unknown>) => Promise<CallToolResult>;
  className?: string;
}) {
  const theme = useTheme();
  const frame = useRef<HTMLIFrameElement>(null);
  const [phase, setPhase] = useState<Phase>({ kind: 'loading' });
  const [height, setHeight] = useState(120);
  const themeRef = useRef(theme);
  themeRef.current = theme;
  const widthRef = useRef(0);
  const calls = useRef(callTool);
  calls.current = callTool;
  const host = useRef<ToolFrameHost | null>(null);
  const input = useMemo(() => toolInput, [JSON.stringify(toolInput)]); // eslint-disable-line react-hooks/exhaustive-deps -- by value

  useEffect(() => {
    let live = true;
    setPhase({ kind: 'loading' });
    readUiResource(sessionId, uri).then((resource) => handUiResource(sessionId, screenDocument(resource.html))).then(
      (address) => { if (live) setPhase({ kind: 'ready', address }); },
      () => { if (live) setPhase({ kind: 'failed' }); },
    );
    return () => { live = false; };
  }, [sessionId, uri]);

  const address = phase.kind === 'ready' ? phase.address : null;
  // A layout effect: the page says its first words once, as soon as its frame loads, and on a slow machine that was before useEffect ran.
  useLayoutEffect(() => {
    if (address === null) return undefined;
    const created = new ToolFrameHost({
      frameWindow: () => frame.current?.contentWindow ?? null,
      context: () => readContext(themeRef.current, widthRef.current),
      onResize: setHeight,
      callTool: (name, args) => calls.current(name, args),
      toolInput: input,
    });
    host.current = created;
    const onMessage = (e: MessageEvent) => created.handleWindowMessage(e);
    window.addEventListener('message', onMessage);
    return () => {
      window.removeEventListener('message', onMessage);
      created.teardown();
      host.current = null;
    };
  }, [address]); // eslint-disable-line react-hooks/exhaustive-deps -- one host per page; the page is keyed by its address

  useEffect(() => {
    if (result) host.current?.showResult(result);
  }, [result, address]);

  useEffect(() => {
    host.current?.contextChanged({ theme });
  }, [theme]);

  if (phase.kind === 'loading') return <Loading />;
  if (phase.kind === 'failed') return <p className="tool-frame-failed" role="alert">{t('toolFrame.failed')}</p>;
  return (
    <iframe
      ref={frame}
      title={title}
      className={className}
      sandbox={FRAME_SANDBOX}
      referrerPolicy="no-referrer"
      src={phase.address}
      style={{ width: '100%', border: 0, height }}
    />
  );
}
