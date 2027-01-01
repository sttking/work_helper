import type { SessionSummary } from './types';

export const isUnread = (row: SessionSummary): boolean => row.unread === true;

/** 읽음 표시를 `readAt` 까지 올린 줄. 이미 그 뒤까지 읽었으면 그대로다 — 읽음은 되돌아가지 않는다. 마지막 답의 시각을 모르면 읽은 것이다. */
export function withRead(row: SessionSummary, readAt: number): SessionSummary {
  if (row.readAt !== undefined && row.readAt >= readAt) return row;
  return { ...row, readAt, unread: row.answeredAt !== undefined ? row.answeredAt > readAt : false };
}
