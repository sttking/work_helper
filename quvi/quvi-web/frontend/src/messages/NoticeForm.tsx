import { useEffect, useRef, useState } from 'react';
import { useHoldsUnsent } from '../desktop/unsent';
import { t } from '../i18n';
import { Button } from '../components/Button';
import { FormGroup } from '../components/FormGroup';
import { PeopleInput } from '../components/PeopleInput';
import { changeNoticeRoom, makeNoticeRoom, noticePeople, roomFailure, type NoticeRoom, type NoticeRooms, type Person } from './api';

const TITLE_MAX = 255;

/** 공지방의 이름, 따라갈 Group, 쓸 사람 — `room` 이 있으면 그 방을 바꾸고, 없으면 새로 만든다. */
export function NoticeForm({ groups, room, onDone, onCancel }: {
  groups: NoticeRooms['groups']; room?: NoticeRoom; onDone: (room: NoticeRoom) => void; onCancel: () => void;
}) {
  const [title, setTitle] = useState(room?.title ?? '');
  const [groupId, setGroupId] = useState(room?.groupId ?? '');
  const [writers, setWriters] = useState<Person[]>(room?.writers ?? []);
  const ids = (list: Person[] = []) => list.map((p) => p.id).join();
  useHoldsUnsent(title.trim() !== (room?.title ?? '') || groupId !== (room?.groupId ?? '') || ids(writers) !== ids(room?.writers), true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [people, setPeople] = useState<Person[] | null>(null);
  const waiting = useRef<Promise<Person[]>>(Promise.resolve([]));

  useEffect(() => {
    setPeople(null);
    if (groupId === '') return;
    let live = true;
    const read = noticePeople(groupId);
    waiting.current = read.catch(() => []);
    read.then((all) => {
      if (!live) return;
      setPeople(all);
      // 쓰는 사람은 그 Group 의 사람이어야 한다 — 따라갈 Group 을 바꾸면 거기 없는 사람은 빠진다.
      const inside = new Set(all.map((p) => p.id));
      setWriters((prev) => prev.filter((p) => inside.has(p.id)));
    }, (e) => { if (live) setError(roomFailure(e)); });
    return () => { live = false; };
  }, [groupId]);

  const find = async (words: string) => {
    const q = words.toLowerCase();
    return (await waiting.current).filter((p) => p.name.toLowerCase().includes(q) || p.id.toLowerCase().includes(q)).slice(0, 50);
  };
  const ready = title.trim() !== '' && groupId !== '' && people !== null;

  async function save() {
    if (!ready || busy) return;
    setBusy(true);
    setError('');
    const input = { title: title.trim(), groupId, writers: writers.map((p) => p.id) };
    try {
      onDone(room === undefined ? await makeNoticeRoom(input) : await changeNoticeRoom(room.id, input));
    } catch (e) {
      setError(roomFailure(e));
      setBusy(false);
    }
  }

  return (
    <form className="form" data-testid="notice-form" onSubmit={(e) => { e.preventDefault(); void save(); }}>
      <FormGroup label={t('rooms.notice.name')} htmlFor="noticeTitle" required>
        <input id="noticeTitle" className="form__input" required maxLength={TITLE_MAX} value={title} onChange={(e) => setTitle(e.target.value)} />
      </FormGroup>
      <FormGroup label={t('rooms.notice.group')} htmlFor="noticeGroup" required hint={t('rooms.notice.groupHint')}>
        <select id="noticeGroup" className="form__input" required value={groupId} onChange={(e) => setGroupId(e.target.value)}>
          <option value="" disabled>{t('rooms.notice.groupPick')}</option>
          {groups.map((g) => <option key={g.id} value={g.id}>{g.name}</option>)}
        </select>
      </FormGroup>
      <FormGroup label={t('rooms.notice.writers')} htmlFor="noticeWriters" hint={t('rooms.notice.writersHint')}>
        <PeopleInput id="noticeWriters" value={writers} onChange={setWriters} find={find} disabled={groupId === ''} />
      </FormGroup>
      {error !== '' && <p className="form__error" role="alert">{error}</p>}
      <div className="form__actions">
        <Button variant="dark" size="sm" onClick={onCancel}>{t('part.cancel')}</Button>
        <Button variant="primary" size="sm" type="submit" disabled={!ready} busy={busy}>{t(room === undefined ? 'rooms.make' : 'part.save')}</Button>
      </div>
    </form>
  );
}
