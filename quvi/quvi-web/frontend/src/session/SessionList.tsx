/** Always the new conversation; `/` is it too, unless the default chat is on. */
export const NEW_CONVERSATION_PATH = '/new';

/** `/session/<id>` → the id; `/` and `/new` → null for a conversation not opened yet; anything else → undefined. */
export function sessionIdOf(pathname: string): string | null | undefined {
  if (pathname === '/' || pathname === NEW_CONVERSATION_PATH) return null;
  const match = /^\/session\/([^/]+)\/?$/.exec(pathname);
  return match ? decodeURIComponent(match[1]) : undefined;
}

export function sessionPath(id: string): string {
  return `/session/${encodeURIComponent(id)}`;
}
