import { t } from '../i18n';
import { ApiError } from './api';

const CARD_REFUSALS: Readonly<Record<string, Parameters<typeof t>[0]>> = {
  'confirmation.pictureMissing': 'confirm.picture.missing',
  'confirmation.pictureSize': 'confirm.picture.size',
  'confirmation.pictureType': 'confirm.picture.type',
};

// What a request to a conversation is refused with, whatever was asked: the agent's own sentence is English, written for a log or an agent.
const REQUEST_REFUSALS: Readonly<Record<string, Parameters<typeof t>[0]>> = {
  'session.busy': 'chat.error.busy',
  'workflow.running': 'chat.error.stillAnswering',
  'session.notRecorded': 'chat.error.notRecorded',
  'server.switching': 'chat.error.serverSwitching',
  'server.answerLost': 'chat.error.answerLost',
  'auth.accountUnavailable': 'auth.error.accountUnavailable',
};

/**
 * The sentence the conversation screen shows for a call that failed — web_quvi describeSendFailure. A failure the agent
 * answered shows only the sentence it wrote for a person (a Universe refusal in the person's own words); one that never reached it (fetch's TypeError) says the connection
 * failed. Any other message is the browser's own wording (a non-JSON 200 body's SyntaxError and the like) and folds into the
 * general sentence.
 */
export function describeFailure(error: unknown): string {
  // The Universe refusals name what the person can do next, in their language (PID-I30 rows 1 and 6).
  if (error instanceof ApiError && error.code === 'session.universeChanged') return t('chat.error.universeChanged');
  if (error instanceof ApiError && error.code === 'room.agentsClosed') return t('rooms.error.agentsClosed');
  if (error instanceof ApiError && error.code === 'universe.notYours') return t('chat.error.universeNotYours');
  if (error instanceof ApiError && error.code === 'orchestrator.notAvailable') return t('chat.error.orchestratorNotAvailable');
  if (error instanceof ApiError && error.code === 'orchestrator.noneAvailable') return t('chat.error.orchestratorNoneAvailable');
  if (error instanceof ApiError && error.code === 'file.noRoom') return t('session.attach.noRoom');
  if (error instanceof ApiError && error.code === 'session.sandboxUnavailable') return t('chat.error.sandboxUnavailable');
  if (error instanceof ApiError && error.code === 'app.notFound') return t('app.error.notFound');
  const refused = error instanceof ApiError ? CARD_REFUSALS[error.code] ?? REQUEST_REFUSALS[error.code] : undefined;
  if (refused !== undefined) return t(refused);
  if (error instanceof ApiError && error.code === 'confirmation.valueRefused') return t('confirm.edit.refused', { why: error.said });
  if (error instanceof ApiError && error.code === 'confirmation.readAgain') return t('confirm.edit.readAgain', { what: error.said });
  // A front proxy refuses a body over its own limit before the agent sees it, with no reason a person can read.
  if (error instanceof ApiError && error.status === 413 && (!error.said || error.code === 'agent.requestTooLarge')) return t('chat.error.bodyTooLarge');
  if (error instanceof ApiError) return error.said || t('chat.error');
  if (error instanceof TypeError || !(error instanceof Error) || error.message === '') return t('chat.unreachable');
  return t('chat.error');
}
