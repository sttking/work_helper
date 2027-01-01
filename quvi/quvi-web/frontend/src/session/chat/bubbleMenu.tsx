import { useCallback, useEffect, useRef, useState, type HTMLAttributes, type MouseEvent, type PointerEvent, type RefCallback } from 'react';
import { showAlert } from '../../components/Toast';
import { t } from '../../i18n';
import { CtxMenu, type CtxMenuItem } from '../data/CtxMenu';
import { selected, useCopies } from '../../screen/copies';
import { copyText } from './copy';
import type { BubbleReactions } from './Reactions';

/** 「복사했어요」를 읽을 만큼 두고 닫는다. */
const DONE_MS = 800;

/** 손가락을 이만큼 대고 있으면 메뉴다. */
export const PRESS_MS = 500;
/** 이보다 덜 움직인 손가락은 아직 가만히 있는 것이다. */
const REST_PX = 10;
/** 오른쪽으로 이만큼 끌었다 놓으면 답한다. */
export const ANSWER_PX = 56;
/** 말풍선이 손가락을 따라가는 끝. */
const FOLLOW_PX = 80;
/** 왼쪽 끝에서 시작한 끌기는 브라우저의 뒤로 가기다. */
const EDGE_PX = 24;

/** 말풍선에 답하는 길 — 메뉴의 한 줄이자, 손가락으로 오른쪽으로 끌었을 때 하는 일. */
export interface BubbleAnswer {
  label: string;
  run: () => void;
  /** 답하는 글 — 복사할 글과 다를 때만. 나뉜 답은 복사가 답 전체이고 인용은 그 말풍선이다. */
  words?: string;
  /** 말풍선에서 골라 둔 글로만 답한다. 없으면 골라 둔 채의 메뉴는 브라우저의 것이다 — 방의 답장은 메시지 전체를 가리킨다. */
  runPicked?: (picked: string) => void;
}

/** 메뉴에만 서는 한 줄. */
export interface BubbleExtra {
  label: string;
  icon: CtxMenuItem['icon'];
  run: () => void;
}

/** 말풍선 안에 스스로 옆으로 굴러가는 것(표·코드)이 있으면 거기서 시작한 끌기는 그것의 것이다. */
function scrollsSideways(from: Element, bubble: Element): boolean {
  for (let el: Element | null = from; el !== null && el !== bubble; el = el.parentElement) {
    if (el.scrollWidth > el.clientWidth + 1 && /auto|scroll/.test(getComputedStyle(el).overflowX)) return true;
  }
  return false;
}

/** 고른 글이 이 말풍선 안에만 있는가. 세 번 눌러 고른 문단은 끝이 다음 글의 맨 앞에 걸린다 — 밖에 걸린 글이 없으면 안이다. */
function pickedWithin(bubble: Element): boolean {
  const selection = window.getSelection();
  if (!selection?.rangeCount) return false;
  const range = selection.getRangeAt(0);
  if (!range.intersectsNode(bubble)) return false;
  const inside = document.createRange();
  inside.selectNodeContents(bubble);
  const outside = range.cloneRange();
  if (range.compareBoundaryPoints(Range.START_TO_START, inside) < 0) {
    outside.setEnd(inside.startContainer, inside.startOffset);
    if (outside.toString().trim() !== '') return false;
  }
  if (range.compareBoundaryPoints(Range.END_TO_END, inside) > 0) {
    outside.setEnd(range.endContainer, range.endOffset);
    outside.setStart(inside.endContainer, inside.endOffset);
    if (outside.toString().trim() !== '') return false;
  }
  return true;
}

/**
 * 말풍선의 메뉴 — 오른쪽 누르기나 길게 누르기로 뜨는 「복사」와 답하기. 손가락으로는 오른쪽으로 끌어도 답한다. 이 말풍선의 글을 골라 둔
 * 채이면 둘 다 고른 글만 가지고 하고, 고른 글이 말풍선 밖에 걸치거나 링크 위이면 브라우저의 메뉴를 그대로 둔다.
 *
 * @param text 복사할 글. 비었으면 복사가 없다
 * @param answer 없으면 답할 수 없는 말이다 — 끌리지도 않는다
 * @param extra 메뉴의 마지막 줄
 */
export function useBubbleMenu(text: string, answer?: BubbleAnswer, extra?: BubbleExtra, reactions?: BubbleReactions) {
  const [at, setAt] = useState<{ x: number; y: number; picked?: string } | null>(null);
  const [done, setDone] = useState(false);
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const press = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const touch = useRef<{ x: number; y: number; bubble: HTMLElement; mayDrag: boolean; dx: number } | null>(null);
  // 길게 눌러 메뉴를 냈다 — 손을 떼며 나는 누름은 그 자리의 단추(파일 열기)의 것이 아니다.
  const pressed = useRef(false);
  // 맥의 브라우저는 오른쪽을 누른 자리의 낱말을 스스로 고른 뒤 메뉴를 부른다 — 사람이 골라 둔 글은 누르기 전에 있던 것이다.
  const before = useRef<string | null>(null);
  useEffect(() => () => { clearTimeout(timer.current); clearTimeout(press.current); }, []);
  const close = useCallback(() => {
    clearTimeout(timer.current);
    setAt(null);
  }, []);
  const none = text === '' && answer === undefined && extra === undefined && reactions === undefined;

  function openAt(x: number, y: number, picked?: string) {
    clearTimeout(timer.current);
    setDone(false);
    setAt({ x, y, picked });
  }

  function onContextMenu(e: MouseEvent) {
    const stood = before.current;
    before.current = null;
    if (none || (e.target as Element).closest('a, input, textarea')) return;
    const now = window.getSelection()?.toString() ?? '';
    if (now !== '' && (stood === null || stood === now)) {
      const picked = selected().trim();
      if (picked === '' || answer?.runPicked === undefined || !pickedWithin(e.currentTarget)) return;
      e.preventDefault();
      openAt(e.clientX, e.clientY, picked);
      return;
    }
    e.preventDefault();
    openAt(e.clientX, e.clientY);
  }

  function letGo() {
    clearTimeout(press.current);
    const held = touch.current;
    touch.current = null;
    if (held !== null) held.bubble.style.transform = '';
    return held;
  }

  function onPointerDown(e: PointerEvent<HTMLElement>) {
    letGo();
    pressed.current = false;
    before.current = e.button === 2 || e.ctrlKey ? window.getSelection()?.toString() ?? '' : null;
    if (none || e.pointerType !== 'touch' || !e.isPrimary) return;
    const from = e.target as Element;
    const { clientX: x, clientY: y, currentTarget: bubble } = e;
    touch.current = { x, y, bubble, dx: 0, mayDrag: answer !== undefined && x >= EDGE_PX && !scrollsSideways(from, bubble) };
    if (from.closest('a, input, textarea')) return;
    // 길게 눌러도 메뉴를 내지 않는 브라우저가 있다 — 내는 브라우저에서는 같은 자리에 한 번 더 열릴 뿐이다.
    press.current = setTimeout(() => {
      letGo();
      pressed.current = true;
      openAt(x, y);
    }, PRESS_MS);
  }

  function onPointerMove(e: PointerEvent<HTMLElement>) {
    const held = touch.current;
    if (held === null || !e.isPrimary) return;
    const dx = e.clientX - held.x;
    const dy = e.clientY - held.y;
    if (held.dx === 0) {
      if (Math.hypot(dx, dy) < REST_PX) return;
      clearTimeout(press.current);
      if (!held.mayDrag || dx <= Math.abs(dy)) {
        letGo();
        return;
      }
    }
    held.dx = Math.max(1, dx);
    held.bubble.style.transform = `translateX(${Math.min(held.dx, FOLLOW_PX)}px)`;
  }

  function onPointerUp() {
    const held = letGo();
    if (held !== null && held.dx >= ANSWER_PX) answer?.run();
  }

  function onClickCapture(e: MouseEvent) {
    if (!pressed.current) return;
    pressed.current = false;
    e.preventDefault();
    e.stopPropagation();
  }

  function copy() {
    if (done) return;
    copyText(at?.picked ?? text).then(
      () => {
        setDone(true);
        timer.current = setTimeout(close, DONE_MS);
      },
      () => {
        close();
        showAlert(t('chat.copyFailed'), 'error');
      },
    );
  }

  const items: CtxMenuItem[] = [];
  const picked = at?.picked;
  if (picked !== undefined || text !== '') items.push({ label: t(done ? 'chat.copy.menuDone' : 'chat.copy.menu'), icon: done ? 'check' : 'copy', keepOpen: true, action: copy });
  if (answer !== undefined) items.push({ label: answer.label, icon: 'reply', action: picked === undefined ? answer.run : () => answer.runPicked?.(picked) });
  if (extra !== undefined && picked === undefined) items.push({ label: extra.label, icon: extra.icon, action: extra.run });
  const menu = at && (items.length > 0 || reactions !== undefined) && <CtxMenu x={at.x} y={at.y} onClose={close} items={items} reactions={picked === undefined ? reactions : undefined} />;
  const bubble: HTMLAttributes<HTMLElement> & { ref: RefCallback<HTMLElement> } = { ref: useCopies(text, answer), onContextMenu, onPointerDown, onPointerMove, onPointerUp, onPointerCancel: letGo, onClickCapture };
  return { bubble, menu };
}
