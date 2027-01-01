import { authFetch } from '../auth/token';

/** The Announcement up now — `{}` from the agent when none is. Times are ISO instants. */
export interface Announcement {
  message?: string;
  level?: 'info' | 'warning';
  expiresAt?: string;
  /** What a dismissal is remembered by: a changed Announcement has a new one. */
  updatedAt?: string;
}

export interface UpdateNote {
  id: number;
  groupName?: string;
  message?: string;
  startsAt?: string;
}

/** A read that did not succeed: `status` is the agent's HTTP status, absent when the agent was not reached. */
export class AnnouncementError extends Error {
  constructor(readonly status?: number) {
    super(status === undefined ? 'unreachable' : `HTTP ${status}`);
  }
}

async function read<T>(path: string): Promise<T> {
  let res: Response;
  try {
    res = await authFetch(path);
  } catch {
    throw new AnnouncementError();
  }
  if (!res.ok) throw new AnnouncementError(res.status);
  return (await res.json()) as T;
}

export const getAnnouncement = () => read<Announcement>('/api/announcement');

/** Latest first. */
export const getUpdates = async () => (await read<{ items?: UpdateNote[] }>('/api/announcement/updates')).items ?? [];
