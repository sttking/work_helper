import { t } from '../../i18n';
import { useEffect, useLayoutEffect, useRef } from 'react';
import { createPortal } from 'react-dom';
import { ICONS } from '@vendor/chat-js/chat/icons.js';
import { DEFAULT_REACTIONS, glyphOf, type BubbleReactions } from '../chat/Reactions';

export interface CtxMenuItem {
  label: string;
  /** `ICONS` 의 이름. */
  icon?: string;
  action: () => void;
  /** 눌러도 닫지 않는다 — 부른 쪽이 결과를 그 자리에서 보이고 닫는다. */
  keepOpen?: boolean;
  /** 하나를 고르는 묶음의 항목 — 고른 것에 체크가 선다. */
  radio?: boolean;
  checked?: boolean;
}

/** 묶음 사이의 가름줄. */
export interface CtxMenuSeparator {
  separator: true;
}

/** 묶음의 이름 — 누를 수 없는 글 한 줄. */
export interface CtxMenuHeading {
  heading: string;
}

/** 우클릭 자리에 뜨는 `.ctx-menu` — web_quvi chat-js/chat/ctx-menu.js 를 옮긴 것. 바깥을 누르거나 Esc·창을 떠나면 닫힌다. */
export function CtxMenu({ x, y, items, reactions, onClose }: { x: number; y: number; items: (CtxMenuItem | CtxMenuSeparator | CtxMenuHeading)[]; reactions?: BubbleReactions; onClose: () => void }) {
  const ref = useRef<HTMLDivElement>(null);

  // 화면 밖으로 넘치면 안쪽으로 당긴다.
  useLayoutEffect(() => {
    const menu = ref.current;
    if (!menu) return;
    const rect = menu.getBoundingClientRect();
    if (rect.right > window.innerWidth) menu.style.left = `${Math.max(0, window.innerWidth - rect.width - 4)}px`;
    if (rect.bottom > window.innerHeight) menu.style.top = `${Math.max(0, window.innerHeight - rect.height - 4)}px`;
  }, [x, y]);

  useEffect(() => {
    const outside = (e: PointerEvent) => {
      if (ref.current && !ref.current.contains(e.target as Node)) onClose();
    };
    const key = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    document.addEventListener('pointerdown', outside, true);
    document.addEventListener('keydown', key, true);
    window.addEventListener('blur', onClose);
    return () => {
      document.removeEventListener('pointerdown', outside, true);
      document.removeEventListener('keydown', key, true);
      window.removeEventListener('blur', onClose);
    };
  }, [onClose]);

  return createPortal(
    <div ref={ref} className="ctx-menu" role="menu" style={{ left: `${x}px`, top: `${y}px` }}>
      {reactions && (
        <div className="ctx-menu-reactions" role="group" aria-label={t('chat.reactions')}>
          {DEFAULT_REACTIONS.map((emoji) => {
            const active = reactions.mine?.has(emoji) ?? false;
            return (
              <button
                key={emoji}
                type="button"
                className={active ? 'ctx-menu-reaction-btn is-mine' : 'ctx-menu-reaction-btn'}
                aria-label={glyphOf(emoji)}
                aria-pressed={active}
                onClick={() => { onClose(); if (!active) reactions.onPick(emoji); }}
              >
                {glyphOf(emoji)}
              </button>
            );
          })}
        </div>
      )}
      {items.map((item, i) => ('separator' in item ? <div key={`sep-${i}`} className="ctx-menu-sep" />
        : 'heading' in item ? <div key={`heading-${i}`} className="ctx-menu-heading">{item.heading}</div> : (
        <button key={item.label} type="button" className={item.checked ? 'ctx-menu-item is-checked' : 'ctx-menu-item'}
          role={item.radio ? 'menuitemradio' : 'menuitem'} aria-checked={item.radio ? !!item.checked : undefined}
          onClick={() => { if (!item.keepOpen) onClose(); item.action(); }}>
          <span className={item.radio ? 'ctx-menu-icon ctx-menu-check' : 'ctx-menu-icon'}
            dangerouslySetInnerHTML={{ __html: item.radio ? ICONS.check : item.icon ? ICONS[item.icon] ?? '' : '' }} />
          <span>{item.label}</span>
        </button>
      )))}
    </div>,
    document.body,
  );
}
