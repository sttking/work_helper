import { act } from '@testing-library/react';
import { vi } from 'vitest';
import { SESSION_CHANGED } from '../session/api';
import type { Room, RoomDetail, RoomMessage } from './api';

/** 시험의 서버 — 방 화면이 부르는 길만 답한다. 받은 쓰기는 `posted` 에 쌓인다. */
export interface RoomServer {
  rooms: Room[];
  keepDays?: { direct?: number; group?: number; notice?: number };
  detail: RoomDetail | null;
  messages: RoomMessage[];
  posted: { path: string; body: unknown }[];
  /** 주소가 맞으면 여느 답 대신 이것을 준다. */
  answer?: (path: string, init?: RequestInit) => Response | Promise<Response> | undefined;
  push: (event: Record<string, unknown>) => void;
}

const encoder = new TextEncoder();

export function roomServer(): RoomServer {
  const server: RoomServer = { rooms: [], detail: null, messages: [], posted: [], push: () => undefined };
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    const own = server.answer?.(url, init);
    if (own) return own;
    if (init?.method === 'POST' && !url.startsWith('/api/auth/')) {
      server.posted.push({ path: url, body: typeof init?.body === 'string' ? JSON.parse(init.body) : undefined });
      return Response.json({});
    }
    if (/^\/api\/sessions\/[^/]+\/stream$/.test(url)) {
      return new Response(new ReadableStream<Uint8Array>({
        start(controller) { server.push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`)); },
      }), { headers: { 'Content-Type': 'text/event-stream' } });
    }
    if (/^\/api\/rooms\/[^/]+\/messages/.test(url)) return Response.json({ messages: server.messages });
    if (/^\/api\/rooms\?/.test(url)) return Response.json({ rooms: server.rooms, keepDays: server.keepDays });
    if (/^\/api\/rooms\/r1$/.test(url)) return server.detail === null ? Response.json({ code: 'room.notFound' }, { status: 404 }) : Response.json(server.detail);
    return Response.json({});
  }));
  return server;
}

export const detail = (over: Partial<RoomDetail> = {}): RoomDetail => ({
  id: 'r1', kind: 'group', name: 'Plans', size: 3, canWrite: true, canInvite: true, canLeave: true, agentsRead: true, canChangeAgentAccess: true,
  agentName: 'Quring', people: [{ id: 'ada', name: 'Ada' }, { id: 'bob', name: 'Bob' }, { id: 'cleo', name: 'Cleo' }], ...over,
});

const NOON = new Date(2026, 5, 10, 12).getTime();
export const said = (id: string, who: string, text: string, over: Partial<RoomMessage> = {}): RoomMessage => ({
  id, type: 'message', authorId: who.toLowerCase(), authorName: who, mine: who === 'Ada', text, at: NOON + Number(id.replace(/\D/g, '')) * 60_000, ...over,
});

export const wait = (ms = 20) => act(async () => { await new Promise((done) => setTimeout(done, ms)); });

/** 서버가 그 방이 달라졌다고 알린다 — 잇달아 온 신호를 모으는 시간까지 기다린다. */
export const changed = async (id = 'r1') => {
  window.dispatchEvent(new CustomEvent(SESSION_CHANGED, { detail: { sessionId: id } }));
  await wait(350);
};
