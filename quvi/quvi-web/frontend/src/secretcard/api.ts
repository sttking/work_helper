import { authFetch } from '../auth/token';
import type { Change } from '../components/ChangeTable';

/**
 * The secret card page's calls. The card token and the typed secrets travel in the request only (the token in the query of
 * the read, everything else in a POST body) — never in a header the agent logs. A refusal carries the agent's `message`, which
 * quvi-data wrote for the person (an invalid, expired or someone else's link, an answered card, a refused apply).
 */

/** The card as quvi-data made it — the fields this page uses; the rest is ignored. */
export interface CardView {
  card: { tool: string; versionId?: number; arguments?: Record<string, unknown> };
  /** What Apply does, in one sentence, and what is read beside it — in the person's words. */
  lead?: string;
  says?: string[];
  targets?: string[];
  changes?: Change[];
  warning?: string;
  secretFields?: string[];
  /** Secret field → its name in the person's words. */
  secretNames?: Record<string, string>;
}

export interface SecretCard {
  card: CardView;
  expiresAt?: number;
  /** Nothing is left to press: the card was applied, cancelled or its client answered first. */
  answered: boolean;
}

export interface IssuedSecret {
  name: string;
  value: string;
}

export interface Applied {
  result?: unknown;
  issued?: IssuedSecret[];
}

/** `status` is the agent's HTTP status, absent when the agent was not reached. `message` is the agent's sentence for the person. */
export class SecretCardError extends Error {
  constructor(readonly status?: number, message = '') {
    super(message);
  }
}

/** `server` is the registered name of the data server that signed the card; a link another MCP client opened has none. */
export interface CardLink {
  card: string;
  server?: string;
}

async function call<T>(path: string, init?: RequestInit): Promise<T> {
  let res: Response;
  try {
    res = await authFetch(path, init);
  } catch {
    // A transport failure's own text can name the address — it carries the card token.
    throw new SecretCardError();
  }
  const text = await res.text();
  let body: { message?: unknown } = {};
  try {
    body = text === '' ? {} : (JSON.parse(text) as { message?: unknown });
  } catch {
    body = {};
  }
  if (!res.ok) throw new SecretCardError(res.status, typeof body.message === 'string' ? body.message : '');
  return body as T;
}

const post = (path: string, body: unknown) =>
  call<never>(path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });

export async function readCard(link: CardLink): Promise<SecretCard> {
  const read = await call<Partial<SecretCard>>(`/api/secret-cards?${new URLSearchParams({ ...link })}`);
  // An answer that is no card is not drawn — the console's card would throw on it, and a blank page says nothing.
  if (read.answered !== true && typeof read.card?.card?.tool !== 'string') throw new SecretCardError(200);
  return { card: read.card as CardView, expiresAt: read.expiresAt, answered: read.answered === true };
}

/** `secrets` is the typed values by field name; sent in the body only. */
export const applyCard = (link: CardLink, secrets: Record<string, string> | undefined) =>
  post('/api/secret-cards/apply', secrets === undefined ? link : { ...link, secrets }) as Promise<Applied>;

export const cancelCard = (link: CardLink) => post('/api/secret-cards/cancel', link);
