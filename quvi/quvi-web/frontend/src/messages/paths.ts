export const MESSAGES_PATH = '/messages';
export const NEW_ROOM_PATH = '/messages/new';

/** `/messages/<id>` → 그 방의 id. 목록과 새 채팅방, 그 밖의 주소는 null. */
export function roomIdOf(pathname: string): string | null {
  if (pathname === NEW_ROOM_PATH) return null;
  const match = /^\/messages\/([^/]+)\/?$/.exec(pathname);
  return match ? decodeURIComponent(match[1]) : null;
}

/** `at` 은 열자마자 보일 말 — 찾은 말로 갈 때 싣는다. */
export function roomPath(id: string, at?: string): string {
  const path = `${MESSAGES_PATH}/${encodeURIComponent(id)}`;
  return at === undefined ? path : `${path}?at=${encodeURIComponent(at)}`;
}

export function isMessagesPath(pathname: string): boolean {
  return /^\/messages(\/[^/]+)?\/?$/.test(pathname);
}
