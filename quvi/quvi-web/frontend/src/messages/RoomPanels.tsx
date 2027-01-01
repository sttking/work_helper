import { useEffect, useRef, useState } from 'react';
import { t } from '../i18n';
import { Button } from '../components/Button';
import { FormGroup } from '../components/FormGroup';
import { Icon } from '../components/Icon';
import { Loading } from '../components/Loading';
import { Modal } from '../components/Modal';
import { PeopleInput } from '../components/PeopleInput';
import { showAlert } from '../components/Toast';
import { fileTitle } from '../session/ResultFile';
import { Avatar } from '../shell/avatar';
import type { FileReads } from '../session/document/document';
import { FileView } from '../session/document/FileView';
import { findPeople, invite, listNoticeRooms, nameRoom, roomFailure, type NoticeRooms, type Person, type RoomDetail } from './api';
import { agentsMark } from '../screen/closed';
import { useDownload } from '../screen/downloads';
import { NoticeForm } from './NoticeForm';

/** 오른쪽 판에 열린 파일 — 받은 파일이거나, 내가 부른 턴의 작업 공간에 있는 파일이다. */
export interface OpenFile {
  /** 받은 파일의 id 나 작업 공간의 이름. */
  id: string;
  name: string;
  size?: number;
  reads: FileReads;
  /** By their press: a failure is told on the screen. */
  download: () => void;
  save: () => Promise<void>;
}

/** 열린 파일 — 오른쪽 판. */
export function PagePanel({ roomId, file, onClose }: { roomId: string; file: OpenFile; onClose: () => void }) {
  const title = fileTitle(file.name);
  const save = t('session.file.download', { name: title });
  const at = useDownload({ what: 'file', name: file.name, open: true, save: file.save });
  return (
    <aside ref={at} className="cv-turn" aria-label={title} data-beside={title} data-testid="room-page">
      <header className="cv-turn-head">
        <b className="cv-turn-title" title={file.name}>{title}</b>
        <Button variant="ghost" size="sm" square onClick={file.download} aria-label={save} data-tooltip={save} data-tooltip-pos="left">
          <Icon name="download" /></Button>
        <Button variant="ghost" size="sm" square onClick={onClose} aria-label={t('part.close')} data-tooltip={t('part.close')}
          data-tooltip-pos="left"><Icon name="close" /></Button>
      </header>
      <FileView name={file.name} size={file.size} source={`${roomId}/${file.id}`} reads={file.reads} onDownload={file.download} />
    </aside>
  );
}

/** 참가자 — 방을 연 사람은 여기서 더 초대한다. */
export function PeopleDialog({ room, onChanged, onClose }: { room: RoomDetail; onChanged: () => void; onClose: () => void }) {
  const [more, setMore] = useState<Person[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const form = useRef<HTMLFormElement>(null);
  const people = room.people ?? [];
  const inside = new Set(people.map((p) => p.id));

  async function add() {
    setBusy(true);
    setError('');
    try {
      await invite(room.id, more.map((p) => p.id));
      setMore([]);
      onChanged();
    } catch (e) {
      setError(roomFailure(e));
    }
    setBusy(false);
    // 누른 단추가 꺼지면 포커스가 창 밖으로 빠져 Esc 가 듣지 않는다 — 이어서 초대할 칸으로 돌려준다.
    form.current?.querySelector('input')?.focus();
  }

  return (
    <Modal open onClose={onClose} title={t('rooms.people.title')} scroll data-testid="room-people" {...agentsMark(room.agentsRead)}>
      {room.canInvite && (
        <form ref={form} className="rooms-bar rooms-bar--to" onSubmit={(e) => { e.preventDefault(); if (more.length > 0) void add(); }}>
          <PeopleInput value={more} onChange={setMore} placeholder={t('rooms.invite.hint')}
            find={async (words) => (await findPeople(words)).filter((p) => !inside.has(p.id))} />
          <Button variant="primary" size="sm" type="submit" disabled={more.length === 0} busy={busy}>{t('rooms.invite')}</Button>
        </form>
      )}
      {error !== '' && <p className="form__error" role="alert">{error}</p>}
      <ul className="room-people">
        {people.map((p) => (
          <li key={p.id}>
            <Avatar id={p.id} name={p.name} />
            <span className="room-row__name" title={p.id}>{p.name}</span>
            {p.id === room.createdBy && <span className="room-count">{t('rooms.people.maker')}</span>}
            {p.stopped && <span className="room-count">{t('rooms.people.stopped')}</span>}
          </li>
        ))}
      </ul>
    </Modal>
  );
}

/** 단체방의 이름 — 비우면 참가자들의 이름으로 돌아간다. */
export function NameDialog({ room, onChanged, onClose }: { room: RoomDetail; onChanged: () => void; onClose: () => void }) {
  const [title, setTitle] = useState(room.title ?? '');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  async function save() {
    setBusy(true);
    try {
      await nameRoom(room.id, title.trim() === '' ? null : title.trim());
      onChanged();
      onClose();
    } catch (e) {
      setError(roomFailure(e));
      setBusy(false);
    }
  }

  return (
    <Modal open onClose={onClose} title={t('rooms.rename')} message={error} {...agentsMark(room.agentsRead)}
      footer={(
        <>
          <Button variant="dark" size="sm" onClick={onClose}>{t('part.cancel')}</Button>
          <Button variant="primary" size="sm" type="submit" form="roomName" busy={busy}>{t('part.save')}</Button>
        </>
      )}>
      <form id="roomName" className="form" onSubmit={(e) => { e.preventDefault(); void save(); }}>
        <FormGroup label={t('rooms.rename.label')} htmlFor="roomTitle" hint={t('rooms.rename.hint')}>
          <input id="roomTitle" className="form__input" maxLength={255} autoFocus value={title} onChange={(e) => setTitle(e.target.value)} />
        </FormGroup>
      </form>
    </Modal>
  );
}

/** 공지방의 이름·따라갈 Group·쓸 사람을 바꾼다. */
export function NoticeDialog({ roomId, agentsRead, onChanged, onClose }: { roomId: string; agentsRead: boolean; onChanged: () => void; onClose: () => void }) {
  const [all, setAll] = useState<NoticeRooms | null>(null);
  useEffect(() => {
    listNoticeRooms().then(setAll, (e) => {
      showAlert(roomFailure(e), 'error');
      onClose();
    });
    // 열릴 때 한 번.
  }, []);
  const room = all?.rooms.find((r) => r.id === roomId);
  return (
    <Modal open onClose={onClose} title={t('rooms.notice.edit')} {...agentsMark(agentsRead)}>
      {all === null || room === undefined ? <Loading center />
        : <NoticeForm groups={all.groups} room={room} onCancel={onClose} onDone={() => { onChanged(); onClose(); }} />}
    </Modal>
  );
}
