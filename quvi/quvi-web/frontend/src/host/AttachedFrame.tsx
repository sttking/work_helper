import { useEffect, useMemo, useRef, useState } from 'react';
import { useTheme } from '../theme';
import { confirmDialog } from '../components/ConfirmDialog';
import { t } from '../i18n';
import { SCREEN_ERROR, attachedDocument, screenStyle } from './attachedScreen';
import { openAppLink } from './link';
import { FRAME_SANDBOX, ToolFrameHost } from './toolFrame';
import { readContext } from './ToolFrameView';
import type { AttachedScreen } from './toolScreen';

/** A page that has not said it is initialized by then is taken down. */
export const READY_WITHIN_MS = 5000;

/**
 * Draws one kept result with the Tool Screen attached to its tool. The page calls no tool and reaches no network: it is handed the
 * result, and can only ask to be resized or to open a link the person approves.
 */
export function AttachedFrame({ screen, hand, title, className, onFailed }: {
  screen: AttachedScreen;
  /** Turns the page into the address the frame opens. */
  hand: (page: string) => Promise<string>;
  title: string;
  className?: string;
  /** Told once. `page` — the page itself did not come up or its script failed, and not the way to it. */
  onFailed: (page: boolean) => void;
}) {
  const theme = useTheme();
  const frame = useRef<HTMLIFrameElement>(null);
  const [height, setHeight] = useState(120);
  const [address, setAddress] = useState<string | null>(null);
  const handRef = useRef(hand);
  handRef.current = hand;
  const themeRef = useRef(theme);
  themeRef.current = theme;
  const failedRef = useRef(onFailed);
  failedRef.current = onFailed;
  const host = useRef<ToolFrameHost | null>(null);
  // The page keeps its state across a theme change: the new values go over the channel, not into a new document.
  const page = useMemo(() => attachedDocument(screen.html ?? '', themeRef.current, document.documentElement.lang || 'en', screenStyle()), [screen]);

  useEffect(() => {
    let told = false;
    let timer = 0;
    const tell = (ofPage: boolean) => {
      if (told) return;
      told = true;
      failedRef.current(ofPage);
    };
    const fail = () => tell(true);
    const created = new ToolFrameHost({
      frameWindow: () => frame.current?.contentWindow ?? null,
      context: () => ({ ...readContext(themeRef.current, frame.current?.clientWidth ?? 0), style: screenStyle() }),
      onResize: setHeight,
      toolInput: screen.input,
      openLink: (url) => openAppLink(url, (asked) => confirmDialog(asked, {
        title: t('toolScreen.linkTitle', { tool: title }),
        confirmLabel: t('app.link.open'),
        cancelLabel: t('part.cancel'),
      })),
      onReady: () => window.clearTimeout(timer),
      onOwn: { [SCREEN_ERROR]: fail },
    });
    host.current = created;
    created.showResult({
      content: screen.content ?? [],
      ...(screen.structuredContent === undefined ? {} : { structuredContent: screen.structuredContent }),
      isError: false,
    });
    const onMessage = (e: MessageEvent) => created.handleWindowMessage(e);
    window.addEventListener('message', onMessage);
    setAddress(null);
    handRef.current(page).then(
      (path) => {
        if (told) return;
        setAddress(path);
        timer = window.setTimeout(fail, READY_WITHIN_MS);
      },
      () => tell(false),
    );
    return () => {
      told = true;
      window.clearTimeout(timer);
      window.removeEventListener('message', onMessage);
      created.teardown();
      host.current = null;
    };
  }, [page]); // eslint-disable-line react-hooks/exhaustive-deps -- one host per page; the page is made from the screen

  useEffect(() => {
    host.current?.contextChanged({ theme, style: screenStyle() });
  }, [theme]);

  return (
    <iframe
      ref={frame}
      title={title}
      className={className}
      sandbox={FRAME_SANDBOX}
      referrerPolicy="no-referrer"
      src={address ?? undefined}
      style={{ width: '100%', border: 0, height }}
    />
  );
}
