import { t } from '../../i18n';
import { NEW_CONVERSATION_PATH, sessionPath } from '../SessionList';
import { fillDraft, NEW_CONVERSATION } from './drafts';

/**
 * 입력 칸에 부탁의 첫머리를 채우고, 그 칸이 있는 화면의 주소를 준다. 보내는 것은 사람이다.
 * `defaultChatId` 가 없으면(끔) 새 대화다.
 */
export function beginAsk(defaultChatId: string | null, words: string): string {
  fillDraft(defaultChatId ?? NEW_CONVERSATION, words);
  return defaultChatId === null ? NEW_CONVERSATION_PATH : sessionPath(defaultChatId);
}

/** 「새 앱 만들기」. */
export function askForNewApp(defaultChatId: string | null): string {
  return beginAsk(defaultChatId, t('shell.newApp.ask'));
}
