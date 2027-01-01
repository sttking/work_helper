import type { MessageReaction } from '../session/chat/Reactions';
import { authFetch } from '../auth/token';
import { saveRead } from '../host/saveBlob';
import { currentLang, t } from '../i18n';
import { lockedDocument } from '../session/canvas/canvas-iframe';
import { ApiError, failure } from '../session/api';
import { describeFailure } from '../session/failure';

/** 사람들이 이야기하는 방의 계약 — `/api/rooms`. 때는 epoch ms 다. */

export type RoomKind = 'direct' | 'group' | 'notice';

export interface Person {
  id: string;
  name: string;
  /** 이 사람을 찾는 다른 이름 — 배포가 별칭으로 정한 것이고 사람을 찾을 때만 온다. */
  also?: string[];
  /** 회수·만료·삭제된 계정이다 — 방의 참가자 명단에서만 온다. */
  stopped?: boolean;
  /** Group 이 메시지를 끈 사람이다 — 태그할 수 없다. 방의 참가자 명단에서만 온다. */
  messagesOff?: boolean;
}

export interface LastWords {
  authorId?: string;
  authorName?: string;
  mine?: boolean;
  text?: string;
  at: number;
  recalled?: boolean;
  /** 말 없이 파일만 보냈을 때 그 수. */
  files?: number;
  agent?: boolean;
}

export interface Room {
  id: string;
  kind: RoomKind;
  name: string;
  /** 나까지 센 참가자 수 — 멈춘 계정은 세지 않는다. */
  people: number;
  last?: LastWords;
  updatedAt: number;
  unread: number;
  /** 내가 부른 에이전트의 답을 아직 읽지 않았다. */
  answered?: boolean;
  /** 1:1 의 상대. */
  personId?: string;
  agentsRead: boolean;
}

/** 말이 사라지기까지의 날 수 — 두고두고 남기는 종류는 없다. */
export interface KeepDays {
  direct?: number;
  group?: number;
  notice?: number;
}

export interface RoomPage {
  rooms: Room[];
  next?: string;
  keepDays?: KeepDays;
}

export interface RoomDetail {
  id: string;
  kind: RoomKind;
  name: string;
  title?: string;
  createdBy?: string;
  /** 공지방에는 없다 — 거기는 수(`size`)만 안다. */
  people?: Person[];
  size: number;
  canWrite: boolean;
  canInvite: boolean;
  canLeave: boolean;
  agentsRead: boolean;
  canChangeAgentAccess: boolean;
  keepDays?: number;
  /** 에이전트를 부르는 이름 — 에이전트가 읽지 않는 방에는 없다. */
  agentName?: string;
  state?: string;
  unread?: number;
  /** 내가 부른 턴이 도는 동안만 — 세션 스트림을 이 번호 뒤부터 읽으면 그 턴이 처음부터 온다. */
  turnAfter?: number;
}

export interface RoomFile {
  id: string;
  name: string;
  size?: number;
}

export interface RoomMessage {
  id: string;
  type: 'message' | 'agent' | 'event';
  authorId?: string;
  authorName?: string;
  mine?: boolean;
  text?: string;
  at: number;
  editedAt?: number;
  recalled?: boolean;
  /** 내 말을 아직 읽지 않은 사람의 수 — 모두 읽었으면 없다. */
  unreadBy?: number;
  files?: RoomFile[];
  /** 이 말이 연 턴, 또는 이 답이 나온 턴. */
  workflowId?: string;
  event?: string;
  people?: Person[];
  /** 아직 공유하지 않아 나만 보는 답. */
  onlyYou?: boolean;
  /** 답장이면 원본의 지금 모습. */
  replyTo?: RoomQuote;
  reactions?: MessageReaction[];
}

export interface RoomQuote {
  id: string;
  authorName?: string;
  /** 첫 줄. 파일만 보낸 말에는 없다. */
  text?: string;
  files?: number;
  /** 원본이 회수됐거나 지워졌다. */
  gone?: boolean;
}

export interface MessagePage {
  messages: RoomMessage[];
  before?: number;
}

export interface FoundRooms {
  rooms: Room[];
  messages: { roomId: string; roomName: string; roomKind: RoomKind; roomPersonId?: string; agentsRead: boolean; message: RoomMessage }[];
}

export interface NoticeRoom {
  id: string;
  title: string;
  groupId: string;
  groupName?: string;
  writers: Person[];
  people: number;
  agentsRead: boolean;
}

export interface NoticeRooms {
  rooms: NoticeRoom[];
  groups: { id: string; name: string }[];
}

export interface NoticeInput {
  title: string;
  groupId: string;
  writers: string[];
}

export const PAGE_MAX = 100;

const ROOMS = '/api/rooms';
const at = (id: string) => `${ROOMS}/${encodeURIComponent(id)}`;

async function read<T>(path: string): Promise<T> {
  const res = await authFetch(path);
  if (!res.ok) throw await failure(res);
  return (await res.json()) as T;
}

async function post<T>(path: string, body: unknown): Promise<T> {
  const res = await authFetch(path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
  if (!res.ok) throw await failure(res);
  const text = await res.text();
  return (text === '' ? {} : JSON.parse(text)) as T;
}

export const listRooms = (cursor?: string, limit = 50) =>
  read<RoomPage>(`${ROOMS}?limit=${limit}${cursor === undefined ? '' : `&cursor=${encodeURIComponent(cursor)}`}`);
export const findRooms = (words: string) => read<FoundRooms>(`${ROOMS}/find?q=${encodeURIComponent(words)}`);
export const findPeople = async (words: string) => (await read<{ people?: Person[] }>(`${ROOMS}/people?q=${encodeURIComponent(words)}`)).people ?? [];

/** 한 사람이면 그 사람과의 1:1(있으면 그 방), 둘 이상이면 새 단체방. */
export const openRoom = (people: string[]) => post<RoomDetail>(ROOMS, { people });
export const getRoom = (id: string) => read<RoomDetail>(at(id));
export const listMessages = (id: string, limit = 50, before?: number) =>
  read<MessagePage>(`${at(id)}/messages?limit=${limit}${before === undefined ? '' : `&before=${before}`}`);

/** 같은 `requestId` 로 다시 보내면 두 번 말하지 않고 처음 결과가 온다. */
export const say = (id: string, text: string, files: string[], requestId: string, replyTo?: string) =>
  post<{ messageId?: string; workflowId?: string }>(`${at(id)}/messages`, { text, files, clientRequestId: requestId, replyTo });
export const editMessage = (id: string, messageId: string, text: string) =>
  post<unknown>(`${at(id)}/messages/${encodeURIComponent(messageId)}/edit`, { text });
export const recallMessage = (id: string, messageId: string) =>
  post<unknown>(`${at(id)}/messages/${encodeURIComponent(messageId)}/recall`, {});
export const readRoom = (id: string, messageId?: string) => post<unknown>(`${at(id)}/read`, messageId === undefined ? {} : { messageId });

export const invite = (id: string, people: string[]) => post<RoomDetail>(`${at(id)}/people`, { people });
export const leaveRoom = (id: string) => post<{ result?: string }>(`${at(id)}/leave`, {});
/** 이름을 비우면 참가자들의 이름으로 돌아간다. */
export const nameRoom = (id: string, title: string | null) => post<RoomDetail>(`${at(id)}/title`, { title });
export const setAgentsRead = (id: string, agentsRead: boolean) => post<RoomDetail>(`${at(id)}/agent-access`, { agentsRead });

export async function uploadRoomFile(id: string, file: File): Promise<RoomFile> {
  const res = await authFetch(`${at(id)}/files?name=${encodeURIComponent(file.name)}`, {
    method: 'POST', headers: { 'Content-Type': 'application/octet-stream' }, body: file,
  });
  if (!res.ok) throw await failure(res);
  return (await res.json()) as RoomFile;
}

export const roomFileAddress = (id: string, fileId: string) => `${at(id)}/files/${encodeURIComponent(fileId)}`;
/** 방의 파일 그대로 — 그 방에 없는 사람은 없는 방의 답을 받는다. */
export const readRoomFile = (id: string, fileId: string): Promise<Response> => authFetch(roomFileAddress(id, fileId));

/** 방의 문서를 화면이 그릴 모양으로 — PDF 이거나 JSON(`session/document/document.ts`). */
export const readRoomPreview = (id: string, fileId: string, range?: string): Promise<Response> =>
  authFetch(`${roomFileAddress(id, fileId)}/preview`, range === undefined ? {} : { headers: { Range: range } });

/** 접근 토큰이 머리에 실려야 해서 링크가 아니라 받아서 저장한다. */
export async function downloadRoomFile(id: string, file: RoomFile): Promise<void> {
  await saveRead(file.name, async () => {
    const res = await readRoomFile(id, file.id);
    if (!res.ok) throw await failure(res);
    return res.blob();
  });
}

/** 받은 HTML 을 여는 주소 — 1 분 안에 한 번만 열린다. 페이지보다 먼저 설 것(정책·가드·읽는 script)은 화면이 준다. */
export const framePath = (id: string, fileId: string) => post<{ path: string }>(`${at(id)}/files/${encodeURIComponent(fileId)}/frame`, { lang: currentLang(), head: lockedDocument('') });

export const listNoticeRooms = () => read<NoticeRooms>(`${ROOMS}/notices`);
/** 그 Group 의 쓸 수 있는 사람들 — 공지방에 쓸 사람은 여기서 고른다. */
export const noticePeople = async (groupId: string) => (await read<{ people?: Person[] }>(`${ROOMS}/notices/people?groupId=${encodeURIComponent(groupId)}`)).people ?? [];
export const makeNoticeRoom = (input: NoticeInput) => post<NoticeRoom>(`${ROOMS}/notices`, input);
export const changeNoticeRoom = (id: string, input: NoticeInput) => post<NoticeRoom>(`${ROOMS}/notices/${encodeURIComponent(id)}`, input);

const REFUSED = {
  'room.notFound': 'rooms.error.notFound',
  'room.agentsClosed': 'rooms.error.agentsClosed',
  'message.calledAgent': 'rooms.error.calledAgent',
  'message.recalled': 'rooms.error.recalled',
  'message.notFound': 'rooms.error.recalled',
  'message.originalGone': 'rooms.error.originalGone',
  'session.busy': 'rooms.error.busy',
  'session.sandboxUnavailable': 'chat.error.sandboxUnavailable',
  'auth.forbidden': 'rooms.error.forbidden',
  'canvas.busy': 'rooms.error.pagesBusy',
} as const;

/** 파일을 올리지 못한 까닭 — 고칠 길이 있는 것만 가른다. */
export function uploadFailure(error: unknown, name: string): string {
  const why = error instanceof ApiError && (error.code === 'file.noRoom' || error.status === 413) ? ` ${describeFailure(error)}` : '';
  return t('rooms.files.failed', { name }) + why;
}

/** 실패를 사람에게 하는 말 — 이 계약의 서버는 까닭을 코드로 준다. */
export function roomFailure(error: unknown): string {
  if (error instanceof ApiError) return t(REFUSED[error.code as keyof typeof REFUSED] ?? 'rooms.error');
  return error instanceof TypeError ? t('chat.unreachable') : t('rooms.error');
}

export async function reactMessage(roomId: string, messageId: string, emoji: string, add?: boolean): Promise<{ ok: boolean; reactions: MessageReaction[] }> {
  return post<{ ok: boolean; reactions: MessageReaction[] }>(`/api/rooms/${encodeURIComponent(roomId)}/messages/${encodeURIComponent(messageId)}/reactions`, add === undefined ? { emoji } : { emoji, add });
}
