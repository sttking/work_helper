import { callAppTool, type AskPerson } from './tools';

/**
 * A screen tool call that failed. `said` is the text of an `isError` result — the sentence quvi wrote for a person — and ''
 * when there is none (a door that did not answer: its code is the message).
 */
export class ToolFailed extends Error {
  constructor(readonly said: string, code = '') {
    super(said || code || 'tool call failed');
  }
}

// The name quvi-data gives itself (`serverInfo.name`): the app tool door finds the attached server by it.
export const DATA_SERVER = 'quvi-data';

/** A screen that only reads: if a confirmation came back anyway, nothing here may approve it. */
export const neverApprove: AskPerson = async () => false;

/**
 * Calls one quvi-data screen tool through the app tool door as app `appId` and reads its answer: `structuredContent`, else the
 * text as JSON. Throws {@link ToolFailed}.
 */
export async function callDataTool<T>(appId: string, name: string, args: Record<string, unknown>, ask: AskPerson): Promise<T> {
  let result;
  try {
    result = await callAppTool(appId, DATA_SERVER, name, args, ask);
  } catch (e: unknown) {
    throw new ToolFailed('', e instanceof Error ? e.message : '');
  }
  const text = result.content.map((c) => c.text).join('\n');
  if (result.isError) throw new ToolFailed(text);
  if (result.structuredContent != null) return result.structuredContent as T;
  try {
    return (text === '' ? {} : JSON.parse(text)) as T;
  } catch {
    throw new ToolFailed('', 'unreadable');
  }
}
