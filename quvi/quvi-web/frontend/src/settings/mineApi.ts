import { callDataTool, neverApprove } from '../host/appData';

/**
 * The calls behind Settings ▸ Mine — quvi-data's screen tools, called through the app tool door as the app `settings`.
 * Their results are web_quvi's REST bodies as they are, so the types name only the fields the screen reads. The window only
 * reads: replying to a VOC, withdrawing it and every release write are the person's to ask the agent for in chat, which calls
 * the same tools. Marking a VOC's answer read is the one call that changes something, and it asks nobody. A failed call is a
 * `ToolFailed` carrying `said`, the sentence quvi wrote.
 */
const APP = 'settings';

// Nothing here asks: `neverApprove` refuses any confirmation that came back anyway.
const call = <T>(name: string, args: Record<string, unknown>) => callDataTool<T>(APP, name, args, neverApprove);

export { stampMs, type Stamp } from '../time';
import type { Stamp } from '../time';

export interface ReleaseRequest {
  id: number;
  reason?: string;
  state?: string;
  displayState?: string;
  requestedDays?: number;
  createdAt?: Stamp;
  requesterNm?: string;
  requesterUserId?: string;
  decidedBy?: string;
  permitUntil?: Stamp;
  decisionNote?: string;
  /** A write's answer names who asked by this one field (contract identity check), the reads by the two above. */
  requestedBy?: string;
}

export interface ReleaseCapability {
  canRequest?: boolean;
  hasRequested?: boolean;
  canDecide?: boolean;
}

/** One page of a list: the rows read so far are the caller's, `total` is what quvi says there is. */
export interface Page<T> {
  rows: T[];
  total: number;
}

/** quvi-data's cap on one page. */
export const PAGE_SIZE = 50;

function pageOf<T>(body: { content?: T[]; items?: T[]; totalElements?: number }): Page<T> {
  const rows = body.content ?? body.items ?? [];
  return { rows, total: Number(body.totalElements) || rows.length };
}

/** The capability rides on the list — it says whether to draw the two release rows at all. */
export async function listReleaseRequests(page: number, size = PAGE_SIZE): Promise<Page<ReleaseRequest> & { capability: ReleaseCapability }> {
  const body = await call<{ content?: ReleaseRequest[]; items?: ReleaseRequest[]; totalElements?: number; capability?: ReleaseCapability }>(
    'ListMyReleaseRequests', { page, size });
  return { ...pageOf(body), capability: body.capability ?? {} };
}
export const getReleaseRequest = (id: number) => call<ReleaseRequest>('GetMyReleaseRequest', { id });

