import { useLayoutEffect, useRef, useState, type RefObject } from 'react';
import { flushSync } from 'react-dom';
import { moves } from '../motion';

/** 사이드바가 접히는 시간과 같다(global-sidebar.css 의 `.gnb`). */
export const FOLD_MS = 200;

interface Fold { target: HTMLElement; shut: Keyframe; full: Keyframe }

/**
 * 여닫히는 자리 하나 — 접히는 동안은 `open` 이 거짓이어도 `shown` 이 참이다. 처음부터 열려 선 것은 움직이지 않고, 움직이는 중에
 * 다시 누르면 그 자리에서 되돌아간다.
 *
 * @param frames 다 펴진 배치에서 불린다 — 접힌 모양과 편 모양을 낸다
 * @param still 참인 동안은 움직이지 않는다 — 움직이던 것도 바로 끝난다
 */
export function useFold<T extends HTMLElement>(open: boolean, frames: (el: T) => Fold, still = false): {
  ref: RefObject<T | null>; shown: boolean; moving: boolean;
} {
  const ref = useRef<T>(null);
  const [kept, setKept] = useState(open);
  const [moving, setMoving] = useState(false);
  const now = useRef(open);
  const running = useRef<Animation | null>(null);
  useLayoutEffect(() => {
    if (still && running.current) {
      running.current.cancel();
      running.current = null;
      delete ref.current?.dataset.folding;
      now.current = open;
      setMoving(false);
      setKept(open);
      return;
    }
    if (now.current === open) return;
    now.current = open;
    if (open) setKept(true);
    if (running.current) {
      running.current.reverse();
      return;
    }
    const el = ref.current;
    if (still || !el || !moves() || typeof el.animate !== 'function') {
      setKept(open);
      return;
    }
    const { target, shut, full } = frames(el);
    el.dataset.folding = '';
    const motion = target.animate(open ? [shut, full] : [full, shut], { duration: FOLD_MS, easing: 'ease', fill: 'both' });
    running.current = motion;
    setMoving(true);
    motion.onfinish = () => {
      if (running.current !== motion) return;
      running.current = null;
      delete el.dataset.folding;
      // 접힌 모양을 걷기 전에 자리부터 뺀다 — 먼저 걷으면 한 번 펴져 보인다.
      flushSync(() => {
        setMoving(false);
        if (!now.current) setKept(false);
      });
      motion.cancel();
    };
  });
  return { ref, shown: open || kept, moving };
}

/**
 * 사이드바를 접거나 편다 — `draw` 가 접힌 모양을 붙이거나 떼고, 그 사이의 움직임은 CSS 전환이 잇는다(global-sidebar.css 의
 * `.gnb[data-folding]`). 전환은 여닫는 동안에만 건다: 늘 걸면 처음 그릴 때와 메시지가 새로 올 때도 줄들이 미끄러진다.
 */
export function foldRail(rail: HTMLElement, draw: () => void): void {
  if (!moves() || typeof rail.getAnimations !== 'function') {
    draw();
    return;
  }
  rail.dataset.folding = '';
  draw();
  const running = rail.getAnimations({ subtree: true });
  void Promise.allSettled(running.map((motion) => motion.finished)).then(() => {
    // 도중에 다시 누르면 앞의 전환은 취소되고 새 전환이 돈다 — 마지막 것이 끝나야 걷는다.
    if (!rail.getAnimations({ subtree: true }).some((motion) => motion.playState === 'running')) delete rail.dataset.folding;
  });
}
