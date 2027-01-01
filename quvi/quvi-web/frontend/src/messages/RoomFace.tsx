import { Icon } from '../components/Icon';
import { cx } from '../components/cx';
import { Avatar } from '../shell/avatar';
import type { RoomKind } from './api';

/** 방의 얼굴 — 1:1 은 상대의 머리글자, 공지방은 확성기, 그룹방은 사람들. */
export function RoomFace({ id, kind, name, personId, size }: { id: string; kind: RoomKind; name: string; personId?: string; size?: 'sm' | 'md' }) {
  if (kind === 'direct') return <Avatar id={personId ?? id} name={name} size={size} />;
  return (
    <span className={cx('avatar avatar--room', size && `avatar--${size}`)} aria-hidden>
      <Icon name={kind === 'notice' ? 'megaphone' : 'users'} />
    </span>
  );
}
