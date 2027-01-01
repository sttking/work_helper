import { useEffect, useState } from 'react';
import { useHoldsUnsent } from '../desktop/unsent';
import { t } from '../i18n';
import { Button, ButtonLink } from '../components/Button';
import { PeopleInput } from '../components/PeopleInput';
import { showAlert } from '../components/Toast';
import { leaveHeld, navigate } from '../shell/router';
import { findPeople, getRoom, listNoticeRooms, openRoom, roomFailure, type NoticeRoom, type NoticeRooms, type Person } from './api';
import { NoticeForm } from './NoticeForm';
import { MESSAGES_PATH, roomPath } from './paths';
import { RoomFace } from './RoomFace';
import { useNoticeManager } from './useNoticeManager';

/** 새 채팅방 — 받는 사람만 고른다. 공지방을 관리하는 사람에게는 공지방을 만들고 바꾸는 자리가 아래에 있다. */
export function NewRoom() {
  const [people, setPeople] = useState<Person[]>([]);
  useHoldsUnsent(people.length > 0, true);
  const [busy, setBusy] = useState(false);
  const manager = useNoticeManager();
  const [notice, setNotice] = useState(false);

  async function make() {
    if (people.length === 0 || busy) return;
    setBusy(true);
    try {
      navigate(roomPath((await openRoom(people.map((p) => p.id))).id), true);
    } catch (e) {
      showAlert(roomFailure(e), 'error');
      setBusy(false);
    }
  }

  return (
    <section className="chat-pane rooms" aria-label={t('rooms.new')}>
      <header className="chat-pane-header chat-pane-header--titled">
        <h2 className="cv-title">{t(notice ? 'rooms.notices' : 'rooms.new')}</h2>
        <span className="cv-grow" />
        {notice ? <Button variant="ghost" size="sm" onClick={() => setNotice(false)}>{t('part.cancel')}</Button>
          : <ButtonLink variant="ghost" size="sm" href={MESSAGES_PATH}>{t('part.cancel')}</ButtonLink>}
      </header>
      <div className="rooms-scroll">
        <div className="rooms-column">
          {notice ? <Notices onClose={() => setNotice(false)} /> : (
            <form onSubmit={(e) => { e.preventDefault(); void make(); }}>
              <label className="rooms-label" htmlFor="roomPeople">{t('rooms.to')}</label>
              <div className="rooms-bar rooms-bar--to">
                <PeopleInput id="roomPeople" large autoFocus value={people} onChange={setPeople} find={findPeople} placeholder={t('rooms.to.hint')} />
                <Button variant="primary" size="lg" className="rooms-pill" type="submit" disabled={people.length === 0} busy={busy}
                  data-testid="make-room">{t('rooms.make')}</Button>
              </div>
              {manager && (
                <Button variant="ghost" size="sm" data-testid="as-notice" onClick={() => setNotice(true)}>{t('rooms.notice.make')}</Button>
              )}
            </form>
          )}
        </div>
      </div>
    </section>
  );
}

/** 공지방 만들기와, 이미 있는 공지방 — 관리하는 사람이 따르는 Group 밖에 있으면 그 방을 열 수 없어 여기서 바꾼다. */
function Notices({ onClose }: { onClose: () => void }) {
  const [all, setAll] = useState<NoticeRooms | null>(null);
  const [editing, setEditing] = useState<NoticeRoom | null>(null);
  const read = () => listNoticeRooms().then(setAll, (e) => showAlert(roomFailure(e), 'error'));
  useEffect(() => { void read(); }, []);

  async function done(room: NoticeRoom) {
    if (editing !== null) {
      showAlert(t('rooms.notice.changed'), 'success');
      setEditing(null);
      void read();
      return;
    }
    // 만든 사람이 그 Group 에 없으면 방은 있어도 그 사람에게는 열리지 않는다.
    const mine = await getRoom(room.id).then(() => true, () => false);
    if (mine) {
      navigate(roomPath(room.id), true);
      return;
    }
    showAlert(t('rooms.notice.madeElsewhere', { name: room.title }), 'success');
    onClose();
  }

  if (all === null) return null;
  return (
    <>
      <NoticeForm key={editing?.id ?? 'new'} groups={all.groups} room={editing ?? undefined} onDone={(room) => void done(room)}
        onCancel={() => (editing === null ? onClose() : setEditing(null))} />
      {editing === null && all.rooms.length > 0 && (
        <>
          <h3 className="rooms-found">{t('rooms.notice.standing')}</h3>
          <ul className="rooms-notices">
            {all.rooms.map((room) => (
              <li key={room.id}>
                <RoomFace id={room.id} kind="notice" name={room.title} />
                <span className="room-row__name">{room.title}</span>
                <span className="room-count">{[room.groupName, t('rooms.people', { n: room.people })].filter(Boolean).join(' · ')}</span>
                <span className="cv-grow" />
                <Button variant="ghost" size="sm" onClick={() => leaveHeld(() => setEditing(room))}>{t('rooms.notice.change')}</Button>
              </li>
            ))}
          </ul>
        </>
      )}
    </>
  );
}
