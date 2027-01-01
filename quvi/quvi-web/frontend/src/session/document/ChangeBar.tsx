import { useEffect, useId, useRef, useState, type RefObject } from 'react';
import { t } from '../../i18n';
import { Button } from '../../components/Button';
import { Icon } from '../../components/Icon';

interface Props {
  /** 비교하는 중이면 null. */
  count: number | null;
  /** 지금 가 있는 곳(0부터) — 아직 가지 않았으면 -1. */
  at: number;
  onGo: (at: number) => void;
  /** 자리를 짚을 수 없는 바뀜 — 지워진 행 같은 것. */
  note?: string;
  /** 어느 한 판이 앞부분뿐이라 그만큼만 견줬다. */
  partial?: boolean;
}

/** 앞 판과 다른 곳의 수와, 그 사이를 오가는 단추. */
export function ChangeBar({ count, at, onGo, note, partial }: Props) {
  const where = useId();
  const says = count === null ? t('document.changes.comparing')
    : count === 0 ? (note ? '' : t('document.changes.none'))
      : at < 0 ? t('document.changes.count', { count }) : t('document.changes.at', { n: at + 1, count });
  return (
    <div className="document-bar document-changes" data-testid="document-changes">
      <span id={where} className="document-bar__at" role="status">{[says, note, partial && count !== null && t('document.changes.partial')].filter(Boolean).join(' · ')}</span>
      {count !== null && count > 0 && (
        <>
          <Button variant="ghost" size="sm" square data-looks="keeps" aria-describedby={where} aria-label={t('document.changes.previous')} data-tooltip={t('document.changes.previous')}
            onClick={() => onGo(at <= 0 ? count - 1 : at - 1)}><Icon name="arrowUp" /></Button>
          <Button variant="ghost" size="sm" square data-looks="keeps" aria-describedby={where} aria-label={t('document.changes.next')} data-tooltip={t('document.changes.next')}
            onClick={() => onGo((at + 1) % count)}><Icon name="arrowDown" /></Button>
        </>
      )}
    </div>
  );
}

/** `area` 안의 `[data-change]` 를 차례로 짚는다 — 처음에는 첫 곳을 보인다. */
export function useChangeSteps(area: RefObject<HTMLElement | null>, count: number | null) {
  const [at, setAt] = useState(-1);
  const first = useRef(true);
  useEffect(() => {
    if (count === null) {
      first.current = true;
      setAt(-1);
    } else if (count > 0 && first.current) {
      first.current = false;
      setAt(0);
    }
  }, [count]);
  useEffect(() => {
    if (at >= 0) show(area.current, `[data-change="${at}"]`);
  }, [area, at]);
  return { at, setAt };
}

/** `area` 안에서만 굴려 `selector` 를 가운데에 둔다 — scrollIntoView 는 바깥의 칸까지 민다. 아직 없으면 false. */
export function show(area: HTMLElement | null, selector: string): boolean {
  const el = area?.querySelector(selector);
  if (!area || !el) return false;
  const spot = el.getBoundingClientRect();
  const view = area.getBoundingClientRect();
  area.scrollTop += spot.top + spot.height / 2 - (view.top + view.height / 2);
  if (spot.left < view.left || spot.right > view.right) area.scrollLeft += spot.left + spot.width / 2 - (view.left + view.width / 2);
  return true;
}
