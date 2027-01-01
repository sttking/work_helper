import { authFetch } from '../auth/token';

/** The screen a tool of the attached data server names (`web-agent.ui-resource`). */
export interface UiResource {
  uri: string;
  mimeType: string;
  html: string;
}

/** The screen could not be read; `code` is the agent's (`data.notFound`, `data.refused`, `data.unavailable`, …). */
export class UiResourceError extends Error {
  constructor(readonly code: string, message: string) {
    super(message);
  }
}

/** Reads one tool screen, as the signed-in person, through the agent — the page never talks to the data server itself. */
export async function readUiResource(sessionId: string, uri: string): Promise<UiResource> {
  const res = await authFetch(`/api/sessions/${encodeURIComponent(sessionId)}/ui-resource?uri=${encodeURIComponent(uri)}`);
  if (!res.ok) {
    const body = (await res.json().catch(() => ({}))) as { code?: string; message?: string };
    throw new UiResourceError(body.code ?? `http.${res.status}`, body.message ?? `HTTP ${res.status}`);
  }
  return (await res.json()) as UiResource;
}

/** Hands the page to the agent for an address the frame opens once — a srcdoc page would inherit the console's policy and run no script. */
export async function handUiResource(sessionId: string, page: string): Promise<string> {
  const res = await authFetch(`/api/sessions/${encodeURIComponent(sessionId)}/ui-resource/frame`, {
    method: 'POST', headers: { 'Content-Type': 'text/html;charset=UTF-8' }, body: page,
  });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return ((await res.json()) as { path: string }).path;
}
