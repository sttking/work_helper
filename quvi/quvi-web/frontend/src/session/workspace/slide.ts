import { steppedAside } from '../../shell/workPane';
import { NARROW } from './narrow';

/**
 * 결과 패널이 여닫히는 두 모양(shell/fold.ts) — 다 펴진 크기 그대로 화면 밖에서 밀려온다. 폭을 0 에서 키우면 안의 페이지가 매 순간 다시
 * 배치된다. 넓은 화면에서는 밀려온 만큼 대화가 좁아지고, 폰에서는 대화를 덮는다.
 */
export function slideOf(panel: HTMLElement, chatSide: 'left' | 'right') {
  if (NARROW.matches) {
    const height = `${panel.getBoundingClientRect().height}px`;
    return { target: panel, shut: { height, transform: 'translateX(100%)' }, full: { height, transform: 'none' } };
  }
  const width = settledWidth(panel);
  const edge = chatSide === 'right' ? 'marginLeft' : 'marginRight';
  return { target: panel, shut: { width: `${width}px`, [edge]: `-${width}px` }, full: { width: `${width}px`, [edge]: '0px' } };
}

/** 다 움직인 뒤의 폭 — 작업창이 함께 비켜 서면 그 자리까지 넓어진 화면에서 잰다. 아니면 끝에서 패널이 한 번 튄다. */
function settledWidth(panel: HTMLElement): number {
  const screen = panel.parentElement!;
  const leaving = steppedAside() ? document.querySelector<HTMLElement>('.work-pane-slot')?.offsetWidth ?? 0 : 0;
  if (leaving > 0) screen.style.marginLeft = `-${leaving}px`;
  const { width } = panel.getBoundingClientRect();
  if (leaving > 0) screen.style.marginLeft = '';
  return width;
}
