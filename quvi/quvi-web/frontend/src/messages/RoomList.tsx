import { useState, type ReactNode, type UIEvent } from 'react';
import { t } from '../i18n';
import { Button, ButtonLink } from '../components/Button';
import { cx } from '../components/cx';
import { EmptyState } from '../components/EmptyState';
import { Icon } from '../components/Icon';
import { Loading, LoadFailed } from '../components/Loading';
import { useTopLoading } from '../components/topLoading';
import { formatDateTime, useTimePrefs } from '../time';
import type { LastWords, Room, RoomKind, RoomMessage } from './api';
import { keepSentence } from './keep';
import { NEW_ROOM_PATH, roomPath } from './paths';
import { plainTags } from '../session/chat/personTags';
import { agentsMark } from '../screen/closed';
import { RoomFace } from './RoomFace';
import { useFound, useRooms } from './useRooms';
import { rowTime } from './when';

/** 목록 줄의 마지막 말 — 단체와 공지는 말한 사람이, 내 말은 「나」가 앞에 붙는다. */
function lastLine(room: Room): string {
  const last = room.last;
  if (last === undefined) return t('rooms.last.none');
  return spoken(room.kind, said(last), { ...last, type: last.agent ? 'agent' : 'message' });
}

function spoken(kind: RoomKind, words: string, by: Pick<RoomMessage, 'type' | 'mine' | 'authorName'>): string {
  const agent = by.type === 'agent';
  if (by.mine && !agent) return t('rooms.last.mine', { words });
  return kind === 'direct' && !agent ? words : t('rooms.last.by', { who: by.authorName ?? t('session.author.unknown'), words });
}

function said(last: LastWords): string {
  if (last.recalled) return t('rooms.recalled');
  if (last.text) return last.text;
  return last.files ? t('rooms.last.files', { n: last.files }) : '';
}

/** 방 목록 — 최근에 말이 온 순서. 찾는 동안에는 이름이 맞는 방과 맞는 말이 대신 선다. */
export function RoomList() {
  const [draft, setDraft] = useState('');
  const words = draft.trim();
  const { rooms, keepDays, failed, busy, refresh, loadMore } = useRooms();
  const { found, failed: findFailed, waiting } = useFound(words);
  useTopLoading(words === '' ? (rooms === null && !failed) : (found === null && !findFailed), words === '' ? failed : findFailed);
  const keep = keepSentence(keepDays);

  function onScroll(e: UIEvent<HTMLDivElement>) {
    const { scrollTop, scrollHeight, clientHeight } = e.currentTarget;
    if (words === '' && scrollHeight - scrollTop - clientHeight < 200) loadMore();
  }

  let body: ReactNode;
  if (words !== '') {
    if (findFailed) body = <LoadFailed center detail={t('rooms.find.failed')} />;
    else if (found === null) body = <Loading center />;
    else if (found.rooms.length + found.messages.length === 0) body = waiting ? <Loading center /> : <EmptyState><p>{t('rooms.find.none')}</p></EmptyState>;
    else {
      body = (
        <>
          {found.rooms.length > 0 && <h3 className="rooms-found">{t('rooms.find.rooms')}</h3>}
          {found.rooms.map((room) => <RoomRow key={room.id} room={room} />)}
          {found.messages.length > 0 && <h3 className="rooms-found">{t('rooms.find.messages')}</h3>}
          {found.messages.map(({ roomId, roomName, roomKind, roomPersonId, agentsRead, message }) => (
            <Row key={message.id} href={roomPath(roomId, message.id)} testId={`found-${message.id}`} at={message.at} agentsRead={agentsRead}
              face={<RoomFace id={roomId} kind={roomKind} name={roomName} personId={roomPersonId} size="md" />}
              name={roomName} line={spoken(roomKind, plainTags(message.text ?? ''), message)} />
          ))}
        </>
      );
    }
  } else if (rooms === null) {
    body = failed ? (
      <EmptyState>
        <p>{t('rooms.loadFailed')}</p>
        <Button size="sm" variant="dark" onClick={refresh}>{t('work.retry')}</Button>
      </EmptyState>
    ) : <Loading center />;
  } else {
    body = (
      <>
        {rooms.map((room) => <RoomRow key={room.id} room={room} />)}
        {rooms.length === 0 && <EmptyState><p>{t('rooms.empty')}</p></EmptyState>}
        {busy && <Loading center />}
      </>
    );
  }

  return (
    <section className="chat-pane rooms" aria-label={t('shell.messages')}>
      <header className="chat-pane-header chat-pane-header--titled"><h2 className="cv-title">{t('shell.messages')}</h2></header>
      {keep !== null && <p className="rooms-keep" data-testid="rooms-keep">{keep}</p>}
      <div className="rooms-scroll" onScroll={onScroll}>
        <div className="rooms-column">
          <div className="rooms-bar">
            <div className="rooms-find">
              <Icon name="search" />
              <input type="search" value={draft} autoComplete="off" maxLength={200} placeholder={t('rooms.find')} aria-label={t('rooms.find')}
                data-testid="rooms-find" onChange={(e) => setDraft(e.target.value)} />
            </div>
            <ButtonLink variant="primary" size="lg" className="rooms-pill" href={NEW_ROOM_PATH} data-testid="new-room">{t('rooms.new')}</ButtonLink>
          </div>
          <div className="rooms-rows" data-testid="rooms">{body}</div>
        </div>
      </div>
    </section>
  );
}

function RoomRow({ room }: { room: Room }) {
  const unread = room.unread > 0 || room.answered === true;
  return (
    <Row href={roomPath(room.id)} testId={`room-${room.id}`} at={room.last?.at ?? room.updatedAt} unread={unread} agentsRead={room.agentsRead}
      face={<RoomFace id={room.id} kind={room.kind} name={room.name} personId={room.personId} size="md" />}
      name={room.name} people={room.kind === 'direct' ? undefined : room.people} line={lastLine(room)} />
  );
}

function Row({ href, testId, face, name, people, line, at, agentsRead, unread = false }: {
  href: string; testId: string; face: ReactNode; name: string; people?: number; line: string; at: number; agentsRead: boolean; unread?: boolean;
}) {
  const prefs = useTimePrefs();
  return (
    <a className={cx('room-row', unread && 'room-row--unread')} href={href} data-testid={testId} {...agentsMark(agentsRead)}>
      {face}
      <span className="room-row__main">
        <span className="room-row__head">
          <span className="room-row__name" translate="no">{name}</span>
          {people !== undefined && <span className="room-count">{t('rooms.people', { n: people })}</span>}
        </span>
        <span className="room-row__last">{line}</span>
      </span>
      <span className="room-row__side">
        <time dateTime={new Date(at).toISOString()} title={formatDateTime(at, prefs)}>{rowTime(at, prefs)}</time>
        {unread && <span className="room-row__dot" role="img" aria-label={t('shell.unread')} />}
      </span>
    </a>
  );
}
