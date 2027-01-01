import { NewRoom } from './NewRoom';
import { NEW_ROOM_PATH, roomIdOf } from './paths';
import { RoomList } from './RoomList';
import { RoomScreen } from './RoomScreen';
import '../session/chat/main.css';
import '../session/session.css';
import './messages.css';

/** 사람들과의 메시지 — 방 목록, 새 채팅방, 방 하나. */
export function MessagesScreen({ path, me }: { path: string; me?: string }) {
  if (path === NEW_ROOM_PATH) return <NewRoom />;
  const id = roomIdOf(path);
  return id === null ? <RoomList /> : <RoomScreen key={id} id={id} me={me} />;
}
