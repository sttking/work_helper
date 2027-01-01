// web_quvi chat-js/chat/chat-pane.js 의 initDock·initGrip — 결과 패널이 열려 있을 때 대화 칸이 하는 두 가지: 폰의 띠(한 줄)와,
// 넓은 화면에서 대화와 패널 사이의 폭 끌기. 띠·손잡이가 보이는 때는 CSS 가 가른다(workspace/workspace.css).
import { useRef, type PointerEvent, type ReactNode, type RefObject } from 'react';
import { t } from '../../i18n';
import { setPersonalPrefs } from '../../personal/prefs';
import { saveSettings } from '../../settings/api';
import { useWorkspaceVersion } from '../workspace/store';
import { Workspace } from '../workspace/workspace';

/**
 * 폰에서 결과 패널이 보이는 동안 대화는 아래 한 줄이다(Workspace.isChatDocked) — 패널을 닫고 대화로 넘어가는 [대화 펴기]와, 패널을 둔 채
 * 입력칸을 여닫는 [질문 입력]. `status` 는 접힌 동안 보이지 않는 대화 머리의 상태다.
 */
export function ChatDock({ input, status }: { input: RefObject<HTMLTextAreaElement | null>; status?: ReactNode }) {
  useWorkspaceVersion();
  const asking = Workspace.dockAsking;
  const toggle = () => {
    Workspace.askInDock(!asking);
    // 접힌 몸은 inert 다 — 펴서 그린 뒤에야 포커스를 받는다.
    if (!asking) requestAnimationFrame(() => input.current?.focus({ preventScroll: true }));
  };
  return (
    <div className="chat-dock">
      <button type="button" id="chatDockExpand" className="chat-dock__button" data-testid="chat-dock-expand"
        onClick={() => { if (Workspace.isChatDocked()) Workspace.close(); }}>
        <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round"
          strokeLinejoin="round" aria-hidden="true"><polyline points="6 15 12 9 18 15" /></svg>
        <span>{t('chat_page.panel.dockExpand')}</span>
      </button>
      {status}
      <button type="button" id="chatDockAsk" className="chat-dock__button" data-testid="chat-dock-ask" aria-expanded={asking}
        aria-controls="chatBody" onClick={toggle}>{t('chat_page.panel.dockAsk')}</button>
    </div>
  );
}

/**
 * 패널이 열려 있을 때의 대화 폭. 값은 화면(`host`)의 `--chat-pane-width` 하나에 심고 상한·하한은 CSS 가 건다. 손잡이는 대화의 패널 쪽
 * 테두리에 서므로 대화가 오른쪽에 서면(「채팅 위치」) 폭을 오른쪽 끝에서 잰다. 놓으면 CSS 가 막아 선 폭을 그 사람의 설정에 남긴다.
 */
export function ChatPaneGrip({ pane, host, side }: {
  pane: RefObject<HTMLElement | null>;
  host: RefObject<HTMLElement | null>;
  side: 'left' | 'right';
}) {
  const dragging = useRef(false);

  // pointer capture 를 쓰는 이유: 커서가 패널의 편집기·표 위로 지나가면 그쪽이 pointermove 를 가져가 드래그가 중간에 끊긴다.
  const down = (e: PointerEvent<HTMLDivElement>) => {
    dragging.current = true;
    e.currentTarget.setPointerCapture?.(e.pointerId);
    e.currentTarget.classList.add('is-dragging');
    document.body.classList.add('is-pane-resizing');
    e.preventDefault();
  };
  const move = (e: PointerEvent<HTMLDivElement>) => {
    if (!dragging.current || !pane.current) return;
    const rect = pane.current.getBoundingClientRect();
    const width = side === 'right' ? rect.right - e.clientX : e.clientX - rect.left;
    host.current?.style.setProperty('--chat-pane-width', `${Math.max(0, width)}px`);
  };
  const end = (e: PointerEvent<HTMLDivElement>) => {
    if (!dragging.current) return;
    dragging.current = false;
    e.currentTarget.releasePointerCapture?.(e.pointerId);
    e.currentTarget.classList.remove('is-dragging');
    document.body.classList.remove('is-pane-resizing');
    if (!pane.current) return;
    // 끈 값이 아니라 선 폭이다 — min·max 밖으로 끌었으면 막힌 자리가 남는다. 저장은 정수 px 로만 받는다.
    const settled = Number.parseFloat(getComputedStyle(pane.current).width);
    if (!Number.isFinite(settled) || settled < 1) return;
    const width = `${Math.round(settled)}px`;
    host.current?.style.setProperty('--chat-pane-width', width);
    saveSettings({ chatPaneWidth: width }).then(setPersonalPrefs, (err) => {
      console.warn('Failed to save chatPaneWidth setting:', err);
    });
  };

  return (
    <div className="chat-pane-grip" id="chatPaneGrip" role="separator" aria-orientation="vertical"
      aria-label={t('chat_page.panel.resize')} data-testid="chat-pane-grip"
      onPointerDown={down} onPointerMove={move} onPointerUp={end} onPointerCancel={end} />
  );
}
